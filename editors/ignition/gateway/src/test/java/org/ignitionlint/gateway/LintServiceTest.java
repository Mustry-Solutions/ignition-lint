package org.ignitionlint.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.ignitionlint.common.model.FileText;
import org.ignitionlint.common.model.FixRequest;
import org.ignitionlint.common.model.FixResult;
import org.ignitionlint.common.model.LintRequest;
import org.ignitionlint.common.model.LintResult;
import org.ignitionlint.common.model.LinterStatus;
import org.ignitionlint.common.model.ProjectFindings;
import org.ignitionlint.gateway.linter.Linter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LintServiceTest {
    private static final String SCRIPT = "ignition/script-python/inventory/code.py";
    private static final String DATA_PATH = "projects/Demo/" + SCRIPT;

    @TempDir Path data;
    private final FakeLinter linter = new FakeLinter();
    private final List<String> notified = new CopyOnWriteArrayList<>();
    private ScheduledExecutorService scheduler;
    private LintService service;

    @BeforeEach
    void setUp() throws Exception {
        Path file = data.resolve(DATA_PATH);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "import os\n");
        scheduler = Executors.newSingleThreadScheduledExecutor();
        service =
                new LintService(
                        data,
                        data.resolve("cache"),
                        linter,
                        new LinterStatus(true, "iglint 0.1.0", "linux-x64", "1.0.0", null),
                        (project, revision) -> notified.add(project + "@" + revision),
                        scheduler);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
    }

    private static String report(String fingerprint, int row) {
        return "[{\"code\":\"SCR102\",\"name\":\"unused-import\",\"severity\":\"warning\","
                + "\"message\":\"`os` imported but unused\",\"filename\":\""
                + DATA_PATH
                + "\",\"location\":{\"row\":"
                + row
                + ",\"column\":8},\"end_location\":{\"row\":"
                + row
                + ",\"column\":10},\"node_path\":\"inventory\",\"fingerprint\":\""
                + fingerprint
                + "\",\"fix\":{\"applicability\":\"safe\",\"message\":\"Remove unused import\","
                + "\"edits\":[{\"filename\":\""
                + DATA_PATH
                + "\",\"content\":\"\",\"location\":{\"row\":"
                + row
                + ",\"column\":1},\"end_location\":{\"row\":"
                + (row + 1)
                + ",\"column\":1}}]},\"url\":null}]";
    }

    @Test
    void reportsGatewayFallbackOnceAndKeepsSuccessfulFindings() {
        String notice =
                "warning: no exact API data for gateway version 8.3.999, using Ignition 8.3";
        assertNull(service.takeGatewayNotice("warning: unrelated notice"));
        linter.next(0, report("fp", 1), "warning: another notice\n" + notice + "\n");
        assertEquals(1, service.projectFindings("Demo", -1, false).findings().size());
        assertNull(service.takeGatewayNotice(notice));
    }

    @Test
    void lintsAProjectOnceAndReportsUnchangedRevisions() {
        linter.next(0, report("fp", 1), "");

        ProjectFindings first = service.projectFindings("Demo", -1, false);
        ProjectFindings again = service.projectFindings("Demo", first.revision(), false);

        assertEquals(1, first.findings().size());
        assertEquals("code.py", first.findings().get(0).dataKey());
        assertEquals("import ".length(), first.findings().get(0).offset());
        assertNull(again.findings());
        assertEquals(first.revision(), again.revision());
        assertEquals(1, linter.calls.size());
        List<String> args = linter.calls.get(0);
        assertTrue(args.containsAll(List.of("check", "--output-format", "json", "projects/Demo")));
    }

    @Test
    void forceLintsAgain() {
        linter.next(0, report("fp", 1), "");
        linter.next(0, "[]", "");

        long first = service.projectFindings("Demo", -1, false).revision();
        ProjectFindings forced = service.projectFindings("Demo", first, true);

        assertTrue(forced.revision() > first);
        assertEquals(List.of(), forced.findings());
    }

    @Test
    void aChangedProjectIsLintedAgainAndDesignersAreTold() throws Exception {
        linter.next(0, report("fp", 1), "");
        linter.next(0, "[]", "");
        service.projectFindings("Demo", -1, false);

        service.projectChanged("Demo");
        CountDownLatch done = new CountDownLatch(1);
        scheduler.schedule(
                done::countDown, LintService.RECHECK_DELAY_MS + 200, TimeUnit.MILLISECONDS);
        done.await(5, TimeUnit.SECONDS);

        assertEquals(2, linter.calls.size());
        // the first lint and the re-lint after the change
        assertEquals(2, notified.size());
        assertTrue(notified.get(1).startsWith("Demo@"));
    }

    @Test
    void aChangedConfigurationIsLintedAgain() throws Exception {
        linter.next(0, report("fp", 1), "");
        linter.next(0, "[]", "");
        long first = service.projectFindings("Demo", -1, false).revision();

        Files.writeString(data.resolve("projects/Demo/iglint.toml"), "ignore = [\"SCR102\"]\n");
        ProjectFindings again = service.projectFindings("Demo", first, false);

        assertTrue(again.revision() > first);
        assertEquals(List.of(), again.findings());
        assertEquals(2, linter.calls.size());
    }

    @Test
    void aConfigurationChangeAboveTheProjectIsPickedUpAndDesignersAreTold() throws Exception {
        linter.next(0, report("fp", 1), "");
        linter.next(0, "[]", "");
        service.projectFindings("Demo", -1, false);

        Files.writeString(data.resolve("iglint.toml"), "ignore = [\"SCR102\"]\n");
        service.checkConfiguration();
        CountDownLatch done = new CountDownLatch(1);
        scheduler.schedule(done::countDown, 200, TimeUnit.MILLISECONDS);
        done.await(5, TimeUnit.SECONDS);

        assertEquals(2, linter.calls.size());
        assertEquals(2, notified.size());
    }

    @Test
    void anUnchangedConfigurationLintsNothing() {
        linter.next(0, report("fp", 1), "");
        service.projectFindings("Demo", -1, false);

        service.checkConfiguration();

        assertEquals(1, linter.calls.size());
    }

    @Test
    void configurationErrorsComeBackAsTheError() {
        linter.next(2, "", "error: iglint.toml:3: unknown rule `FOO`\n");

        ProjectFindings result = service.projectFindings("Demo", -1, false);

        assertEquals("error: iglint.toml:3: unknown rule `FOO`", result.error());
        assertEquals(List.of(), result.findings());
    }

    @Test
    void unknownAndUnsafeProjectNamesAreRefused() {
        assertEquals(
                "project Nope does not exist on this gateway",
                service.projectFindings("Nope", -1, false).error());
        assertEquals("invalid project name", service.projectFindings("../x", -1, false).error());
        assertTrue(linter.calls.isEmpty());
    }

    @Test
    void unsavedTextIsLintedFromStandardInput() {
        linter.next(0, report("fp", 2), "");

        LintResult result =
                service.lint(
                        new LintRequest("Demo", List.of(new FileText(SCRIPT, "# a\nimport os\n"))));

        assertNull(result.error());
        LintResult.FileFindings file = result.files().get(0);
        assertEquals(SCRIPT, file.file());
        // row 2, column 8 of the unsaved text, not of the file on disk
        assertEquals("# a\nimport ".length(), file.findings().get(0).offset());
        assertEquals("# a\nimport os\n", linter.stdins.get(0));
        assertTrue(linter.calls.get(0).containsAll(List.of("--stdin-filename", DATA_PATH)));
    }

    @Test
    void pathsOutsideTheProjectAreRefused() {
        LintResult result =
                service.lint(new LintRequest("Demo", List.of(new FileText("../../etc/x.py", ""))));

        assertNotNull(result.files().get(0).error());
        assertTrue(linter.calls.isEmpty());
    }

    @Test
    void oneFixIsComputedOnTheGivenText() {
        linter.next(0, report("fp", 1), "");

        FixResult result =
                service.fix(
                        new FixRequest(
                                "Demo",
                                SCRIPT,
                                "import os\nx = 1\n",
                                List.of(new FixRequest.Target("fp", 1, 8))));

        assertNull(result.error());
        assertEquals("x = 1\n", result.text());
        assertEquals(1, result.applied());
    }

    @Test
    void aFindingThatIsGoneCannotBeFixed() {
        linter.next(0, "[]", "");

        FixResult result =
                service.fix(
                        new FixRequest(
                                "Demo",
                                SCRIPT,
                                "x = 1\n",
                                List.of(new FixRequest.Target("fp", 1, 1))));

        assertEquals("The finding is no longer there.", result.error());
    }

    @Test
    void ofIdenticalFindingsTheOneAtThePositionIsFixed() {
        String first = report("fp", 1);
        String second = report("fp", 2);
        linter.next(0, "[" + inner(first) + "," + inner(second) + "]", "");

        FixResult result =
                service.fix(
                        new FixRequest(
                                "Demo",
                                SCRIPT,
                                "import os\nimport os  # two\nx = 1\n",
                                List.of(new FixRequest.Target("fp", 2, 8))));

        assertEquals(1, result.applied());
        assertEquals("import os\nx = 1\n", result.text());
    }

    private static String inner(String array) {
        return array.substring(1, array.length() - 1);
    }

    @Test
    void severalFixesApplyInTurnOnTheTextTheyLeave() {
        linter.next(0, report("a", 1), "");
        linter.next(0, report("b", 1), "");

        FixResult result =
                service.fix(
                        new FixRequest(
                                "Demo",
                                SCRIPT,
                                "import os\nimport re\nx = 1\n",
                                List.of(
                                        new FixRequest.Target("a", 1, 8),
                                        new FixRequest.Target("b", 1, 8))));

        assertEquals(2, result.applied());
        assertEquals("x = 1\n", result.text());
        assertEquals("import re\nx = 1\n", linter.stdins.get(1));
    }

    @Test
    void projectEventsDoNotWaitForARunningLint() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        linter.blockNext(running, release);
        Thread request = new Thread(() -> service.projectFindings("Demo", -1, false));
        request.start();
        assertTrue(running.await(5, TimeUnit.SECONDS));

        long start = System.nanoTime();
        service.projectChanged("Demo");
        service.checkConfiguration();
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        release.countDown();
        request.join(5_000);
        assertTrue(tookMs < 1_000, "project events waited " + tookMs + " ms");
    }

    @Test
    void revisionsDoNotStartOverWhenTheGatewayRestarts() {
        linter.next(0, "[]", "");

        long revision = service.projectFindings("Demo", -1, false).revision();

        assertTrue(revision > 1_000_000_000_000L, "revision " + revision);
    }

    /** Answers runs in order with canned results and records what it was given. */
    static final class FakeLinter implements Linter {
        final List<List<String>> calls = new CopyOnWriteArrayList<>();
        final List<String> stdins = new CopyOnWriteArrayList<>();
        private final List<Result> results = new ArrayList<>();
        private CountDownLatch running;
        private CountDownLatch release;

        void next(int exit, String stdout, String stderr) {
            results.add(new Result(exit, stdout.getBytes(StandardCharsets.UTF_8), stderr, 5));
        }

        /** The next run tells {@code running} it started and waits for {@code release}. */
        void blockNext(CountDownLatch running, CountDownLatch release) {
            this.running = running;
            this.release = release;
        }

        @Override
        public Result run(List<String> args, byte[] stdin, Duration timeout)
                throws InterruptedException {
            CountDownLatch r = running;
            CountDownLatch g = release;
            running = null;
            if (r != null) {
                r.countDown();
                g.await(10, TimeUnit.SECONDS);
            }
            return answer(args, stdin);
        }

        private synchronized Result answer(List<String> args, byte[] stdin) {
            calls.add(List.copyOf(args));
            if (stdin != null) {
                stdins.add(new String(stdin, StandardCharsets.UTF_8));
            }
            return results.isEmpty() ? new Result(0, "[]".getBytes(), "", 1) : results.remove(0);
        }
    }
}
