package dev.bwdesigngroup.lint.gateway.linter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class FixEditsTest {
    private static final String FILE = "projects/Demo/ignition/script-python/a/code.py";

    private static Diagnostic.Edit edit(int r1, int c1, int r2, int c2, String content) {
        return new Diagnostic.Edit(
                FILE,
                content,
                new Diagnostic.Position(r1, c1),
                new Diagnostic.Position(r2, c2),
                null,
                null);
    }

    @Test
    void removesALine() {
        String text = "import os\nimport re\nx = re.compile('a')\n";
        Diagnostic.Fix fix =
                new Diagnostic.Fix("safe", "Remove", List.of(edit(1, 1, 2, 1, "")), null);

        assertEquals("import re\nx = re.compile('a')\n", FixEdits.apply(text, FILE, fix));
    }

    @Test
    void appliesSeveralEditsAgainstTheOriginalPositions() {
        String text = "a is 0\nb is 1\n";
        Diagnostic.Fix fix =
                new Diagnostic.Fix(
                        "unsafe",
                        "Use ==",
                        List.of(edit(1, 3, 1, 5, "=="), edit(2, 3, 2, 5, "==")),
                        null);

        assertEquals("a == 0\nb == 1\n", FixEdits.apply(text, FILE, fix));
    }

    @Test
    void editsInAnotherFileAreRefused() {
        Diagnostic.Fix fix =
                new Diagnostic.Fix(
                        "safe",
                        "x",
                        List.of(
                                new Diagnostic.Edit(
                                        "projects/Demo/other/code.py", "", null, null, 0, 1)),
                        null);

        assertThrows(IllegalArgumentException.class, () -> FixEdits.apply("abc", FILE, fix));
    }

    @Test
    void overlappingEditsAreRefused() {
        Diagnostic.Fix fix =
                new Diagnostic.Fix(
                        "safe", "x", List.of(edit(1, 1, 1, 4, ""), edit(1, 2, 1, 3, "y")), null);

        assertThrows(IllegalArgumentException.class, () -> FixEdits.apply("abcdef", FILE, fix));
    }
}
