package dev.bwdesigngroup.lint.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.bwdesigngroup.lint.common.model.FileText;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.FixRequest;
import dev.bwdesigngroup.lint.common.model.FixResult;
import dev.bwdesigngroup.lint.common.model.LintRequest;
import dev.bwdesigngroup.lint.common.model.LintResult;
import dev.bwdesigngroup.lint.common.model.LinterStatus;
import dev.bwdesigngroup.lint.common.model.ProjectFindings;
import dev.bwdesigngroup.lint.gateway.linter.LinterInstaller;
import dev.bwdesigngroup.lint.gateway.linter.LinterProcess;
import dev.bwdesigngroup.lint.gateway.linter.Platform;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The bundled linter on the LintDemo example, as the gateway runs it: unpacked from the jar's
 * resources, in a data folder holding {@code projects/LintDemo}.
 */
class BundledLinterTest {
    private static final Path DEMO = Path.of("..", "examples", "projects", "LintDemo");
    private static final String SCRIPT = "ignition/script-python/inventory/code.py";

    @TempDir Path temp;
    private ScheduledExecutorService scheduler;
    private LintService service;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(Platform.current() != null, "no bundled linter for this platform");
        Path data = temp.resolve("data");
        copy(DEMO, data.resolve("projects").resolve("LintDemo"));
        LinterInstaller.Installed installed =
                LinterInstaller.install(temp.resolve("bin"), null, Platform.current());
        scheduler = Executors.newSingleThreadScheduledExecutor();
        service =
                new LintService(
                        data,
                        temp.resolve("cache"),
                        new LinterProcess(installed.executable(), data, 2),
                        new LinterStatus(true, null, installed.platform(), null, null),
                        (p, r) -> {},
                        scheduler);
    }

    @AfterEach
    void tearDown() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    @Test
    void findsTheDemoProblems() {
        ProjectFindings result = service.projectFindings("LintDemo", -1, false);

        assertNull(result.error());
        Set<String> codes =
                result.findings().stream().map(Finding::code).collect(Collectors.toSet());
        assertTrue(
                codes.containsAll(
                        Set.of("SCR101", "SCR102", "SCR106", "BIND004", "BIND009", "REF001")),
                codes::toString);
        Finding unused =
                result.findings().stream()
                        .filter(f -> f.code().equals("SCR103") && f.nodePath().startsWith("root/"))
                        .findFirst()
                        .orElseThrow();
        assertEquals("views", unused.typeId());
        assertEquals("Inventory/Overview", unused.resourcePath());
        assertNotNull(unused.embedded());
        assertTrue(unused.embedded().text().contains("qty = 5"));
        assertEquals(
                "qty",
                unused.embedded()
                        .text()
                        .substring(
                                unused.embedded().offset(),
                                unused.embedded().offset() + unused.embedded().length()));
    }

    @Test
    void lintsUnsavedTextAndFixesIt() throws IOException {
        String text = Files.readString(DEMO.resolve(SCRIPT)).replace("import os", "import os, re");

        LintResult lint =
                service.lint(new LintRequest("LintDemo", List.of(new FileText(SCRIPT, text))));
        List<Finding> unused =
                lint.files().get(0).findings().stream()
                        .filter(f -> f.code().equals("SCR102"))
                        .toList();
        FixResult fixed =
                service.fix(
                        new FixRequest(
                                "LintDemo",
                                SCRIPT,
                                text,
                                List.of(
                                        new FixRequest.Target(
                                                unused.get(0).fingerprint(),
                                                unused.get(0).line(),
                                                unused.get(0).column()))));

        assertEquals(2, unused.size());
        assertNull(fixed.error());
        assertEquals(1, fixed.applied());
        assertTrue(fixed.text().length() < text.length());
    }

    @Test
    void knowsItsRules() {
        String docs = service.ruleDocs("SCR101");

        assertNotNull(docs);
        assertTrue(docs.contains("undefined"), docs);
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        }
    }
}
