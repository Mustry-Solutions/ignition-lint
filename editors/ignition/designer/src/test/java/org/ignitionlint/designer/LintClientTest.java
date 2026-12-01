package org.ignitionlint.designer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.ignitionlint.common.model.Finding;
import org.ignitionlint.common.model.LintRequest;
import org.ignitionlint.common.model.LintResult;
import org.ignitionlint.common.model.LinterStatus;
import org.ignitionlint.common.model.ProjectFindings;
import org.ignitionlint.common.model.Severity;
import org.ignitionlint.common.model.Wire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LintClientTest {
    private static final String AUDIT = "ignition/script-python/general/audit/code.py";
    private static final String FILES = "ignition/script-python/general/files/code.py";

    private final FakeGateway gateway = new FakeGateway();
    private LintClient client;

    @BeforeEach
    void setUp() throws Exception {
        gateway.saved =
                List.of(
                        TestFindings.script("SCR102", Severity.WARNING, "general/audit", 3, 20, 2),
                        TestFindings.script("SCR101", Severity.ERROR, "general/files", 9, 90, 4));
        client = new LintClient("Demo", gateway, Runnable::run);
        client.start();
        client.drain();
    }

    @AfterEach
    void tearDown() {
        client.stop();
    }

    @Test
    void startsWithTheSavedFindingsWorstFirst() {
        assertTrue(client.isReady());
        assertEquals("iglint 0.1.0", client.status().version());
        assertEquals(List.of("SCR101", "SCR102"), codes(client.findings()));
        assertEquals(new Counts(1, 1, 0, 0), client.counts());
    }

    @Test
    void anUnsavedFileReplacesItsSavedFindings() throws Exception {
        gateway.lintAnswer =
                List.of(TestFindings.script("SCR106", Severity.WARNING, "general/audit", 2, 5, 6));

        client.sync(Map.of(AUDIT, "unsaved text"), f -> false);
        client.drain();

        assertEquals(List.of("SCR101", "SCR106"), codes(client.findings()));
        assertEquals("unsaved text", client.lintedText(AUDIT));
        assertNull(client.lintedText(FILES));
        assertEquals(1, gateway.lintRequests.size());
    }

    @Test
    void theSameUnsavedTextIsNotLintedTwice() throws Exception {
        client.sync(Map.of(AUDIT, "a"), f -> false);
        client.drain();
        client.sync(Map.of(AUDIT, "a"), f -> false);
        client.drain();

        assertEquals(1, gateway.lintRequests.size());
    }

    @Test
    void afterASaveOverlaysGiveWayToTheGatewaysNewFindings() throws Exception {
        gateway.lintAnswer = List.of();
        client.sync(Map.of(AUDIT, "fixed"), f -> false);
        client.drain();
        assertEquals(List.of("SCR101"), codes(client.findings()));

        gateway.saved =
                List.of(TestFindings.script("SCR101", Severity.ERROR, "general/files", 9, 90, 4));
        gateway.revision++;
        client.projectSaved();
        client.drain();
        client.sync(Map.of(), f -> false);

        assertNull(client.lintedText(AUDIT));
        assertEquals(List.of("SCR101"), codes(client.findings()));
    }

    @Test
    void aSaveAsksForALintThatStartsAfterIt() throws Exception {
        client.projectSaved();
        client.drain();

        assertTrue(gateway.lastForce);
    }

    @Test
    void overlaysStayWhileTheSavedFindingsPredateTheSave() throws Exception {
        gateway.lintAnswer = List.of();
        client.sync(Map.of(AUDIT, "fixed"), f -> false);
        client.drain();
        gateway.failNext = "timed out";

        client.projectSaved();
        client.drain();
        client.sync(Map.of(), f -> false);

        assertEquals("fixed", client.lintedText(AUDIT));
    }

    @Test
    void unsavedTextsAreLintedWhileTheProjectIsChecked() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        gateway.beforeProjectFindings =
                () -> {
                    checking.countDown();
                    await(release);
                };
        gateway.lintAnswer =
                List.of(TestFindings.script("SCR106", Severity.WARNING, "general/audit", 2, 5, 6));
        ExecutorService ui = Executors.newSingleThreadExecutor();
        LintClient busy = new LintClient("Demo", gateway, ui);
        try {
            ui.submit(busy::start).get();
            assertTrue(checking.await(5, TimeUnit.SECONDS));

            ui.submit(() -> busy.sync(Map.of(AUDIT, "unsaved text"), f -> false)).get();
            long deadline = System.currentTimeMillis() + 5_000;
            while (ui.submit(() -> busy.lintedText(AUDIT)).get() == null
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }

            assertEquals("unsaved text", ui.submit(() -> busy.lintedText(AUDIT)).get());
            assertTrue(ui.submit(busy::isBusy).get(), "the project check is still running");
        } finally {
            release.countDown();
            busy.stop();
            ui.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void manyUnsavedFilesAreSentInBatches() throws Exception {
        Map<String, String> unsaved = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 25; i++) {
            unsaved.put("ignition/script-python/m" + i + "/code.py", "x = " + i);
        }

        client.sync(unsaved, f -> false);
        client.drain();

        assertEquals(3, gateway.lintRequests.size());
        for (LintRequest r : gateway.lintRequests) {
            assertTrue(r.files().size() <= LintClient.LINT_BATCH);
        }
        assertEquals("x = 24", client.lintedText("ignition/script-python/m24/code.py"));
    }

    @Test
    void aFileErrorClearsWhenTheFileLintsAgain() throws Exception {
        gateway.fileError = "the linter is busy; try again";
        client.sync(Map.of(AUDIT, "a"), f -> false);
        client.drain();
        assertEquals("the linter is busy; try again", client.error());

        gateway.fileError = null;
        client.sync(Map.of(AUDIT, "b"), f -> false);
        client.drain();

        assertNull(client.error());
        assertEquals("b", client.lintedText(AUDIT));
    }

    @Test
    void deletedResourcesAreHidden() {
        client.sync(Map.of(), FILES::equals);

        assertEquals(List.of("SCR102"), codes(client.findings()));
        assertEquals(List.of(), client.findingsFor(FILES));
    }

    @Test
    void notificationsForOtherProjectsAreIgnored() throws Exception {
        int before = gateway.projectCalls;

        gateway.push.accept("{\"project\":\"Other\",\"revision\":9}");
        client.drain();
        gateway.push.accept("{\"project\":\"Demo\",\"revision\":9}");
        client.drain();

        assertEquals(before + 1, gateway.projectCalls);
    }

    @Test
    void aGatewayErrorIsReported() throws Exception {
        gateway.error = "error: iglint.toml:1: unknown key";

        client.refreshSaved(true);
        client.drain();

        assertEquals("error: iglint.toml:1: unknown key", client.error());
        assertFalse(client.isBusy());
    }

    private static List<String> codes(List<Finding> findings) {
        List<String> out = new ArrayList<>();
        findings.forEach(f -> out.add(f.code()));
        return out;
    }

    /** Answers from fields the tests set. */
    static final class FakeGateway implements LintGateway {
        List<Finding> saved = List.of();
        List<Finding> lintAnswer = List.of();
        long revision = 1;
        String error;
        String failNext;
        String fileError;
        boolean lastForce;
        int projectCalls;
        final List<LintRequest> lintRequests = new CopyOnWriteArrayList<>();
        Consumer<String> push;
        volatile Runnable beforeProjectFindings;

        @Override
        public String status() {
            return Wire.GSON.toJson(new LinterStatus(true, "iglint 0.1.0", "linux-x64", "1", null));
        }

        @Override
        public String projectFindings(String project, long knownRevision, boolean force) {
            Runnable before = beforeProjectFindings;
            if (before != null) {
                before.run();
            }
            projectCalls++;
            lastForce = force;
            if (failNext != null) {
                String message = failNext;
                failNext = null;
                throw new IllegalStateException(message);
            }
            if (knownRevision == revision && !force && error == null) {
                return Wire.GSON.toJson(
                        new ProjectFindings(project, revision, now(), 1, null, null));
            }
            return Wire.GSON.toJson(new ProjectFindings(project, revision, now(), 1, saved, error));
        }

        @Override
        public String lint(String requestJson) {
            LintRequest request = Wire.GSON.fromJson(requestJson, LintRequest.class);
            lintRequests.add(request);
            List<LintResult.FileFindings> files = new ArrayList<>();
            request.files()
                    .forEach(
                            f ->
                                    files.add(
                                            new LintResult.FileFindings(
                                                    f.file(),
                                                    fileError == null ? lintAnswer : List.of(),
                                                    fileError)));
            return Wire.GSON.toJson(new LintResult(files, null));
        }

        @Override
        public String fix(String requestJson) {
            return "{}";
        }

        @Override
        public String ruleDocs(String code) {
            return null;
        }

        @Override
        public void subscribe(Consumer<String> onJson) {
            push = onJson;
        }

        @Override
        public void unsubscribe() {
            push = null;
        }

        private static long now() {
            return System.currentTimeMillis();
        }
    }
}
