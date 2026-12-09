package org.ignitionlint.designer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.ignitionlint.common.IgnitionLintConstants;
import org.junit.jupiter.api.Test;

class FixerTest {
    /** The marker the Designer writes: the bundled linter's name. */
    private static final String MARK = "# " + IgnitionLintConstants.LINTER_NAME + ": ";

    @Test
    void appendsASuppressionToTheLine() {
        assertEquals(
                "import os  " + MARK + "ignore[SCR102]\nx = 1\n",
                Fixer.withSuppression("import os\nx = 1\n", 1, "SCR102"));
    }

    @Test
    void joinsAnExistingSuppression() {
        assertEquals(
                "x = y  # iglint: ignore[SCR101, SCR103]\n",
                Fixer.withSuppression("x = y  # iglint: ignore[SCR101]\n", 1, "SCR103"));
    }

    @Test
    void keepsCrLfAndTheLastLine() {
        assertEquals("a\r\nb  " + MARK + "ignore[X1]", Fixer.withSuppression("a\r\nb   ", 2, "X1"));
        assertEquals("a  " + MARK + "ignore[X1]\r\nb", Fixer.withSuppression("a\r\nb", 1, "X1"));
    }

    @Test
    void joinsASuppressionWithTheCurrentMarker() {
        assertEquals(
                "x = y  # ignition-lint: ignore[SCR101, SCR103]\n",
                Fixer.withSuppression("x = y  # ignition-lint: ignore[SCR101]\n", 1, "SCR103"));
    }

    @Test
    void anAlreadySuppressedCodeChangesNothing() {
        String text = "x  # iglint: ignore[SCR101]\n";

        assertEquals(text, Fixer.withSuppression(text, 1, "SCR101"));
    }

    @Test
    void aLineContinuedWithABackslashCannotTakeAComment() {
        assertNull(Fixer.withSuppression("x = 1 + \\\n    y\n", 1, "SCR101"));
    }

    @Test
    void aLineThatOpensATripleQuotedStringCannotTakeAComment() {
        assertNull(Fixer.withSuppression("q = \"\"\"SELECT a\nFROM t\"\"\"\n", 1, "SEC001"));
    }

    @Test
    void theLineThatClosesAStringCanTakeOne() {
        assertEquals(
                "q = \"\"\"SELECT a\nFROM t\"\"\".format(x)  " + MARK + "ignore[SEC001]\n",
                Fixer.withSuppression("q = \"\"\"SELECT a\nFROM t\"\"\".format(x)\n", 2, "SEC001"));
    }

    @Test
    void aLineInsideBracketsCanTakeOne() {
        assertEquals(
                "f(a,  " + MARK + "ignore[SCR101]\n  b)\n",
                Fixer.withSuppression("f(a,\n  b)\n", 1, "SCR101"));
    }

    @Test
    void aHashInAStringIsNotAComment() {
        assertEquals(
                "x = \"# iglint: ignore[A1]\"  " + MARK + "ignore[SCR101]\n",
                Fixer.withSuppression("x = \"# iglint: ignore[A1]\"\n", 1, "SCR101"));
    }

    @Test
    void anotherCommentKeepsItsPlaceBehindTheSuppression() {
        assertEquals(
                "x = 1  " + MARK + "ignore[SCR103]  # keep for later\n",
                Fixer.withSuppression("x = 1  # keep for later\n", 1, "SCR103"));
    }

    @Test
    void aBareIgnoreAlreadySuppressesEverything() {
        String text = "x = y  # iglint: ignore\n";

        assertEquals(text, Fixer.withSuppression(text, 1, "SCR101"));
    }

    @Test
    void anIgnoreFileCommentIsLeftAlone() {
        assertNull(Fixer.withSuppression("# iglint: ignore-file[SCR102]\n", 1, "SCR101"));
    }

    @Test
    void aLineThatDoesNotExistIsNull() {
        assertNull(Fixer.withSuppression("x\n", 5, "SCR101"));
    }
}
