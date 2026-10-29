package dev.bwdesigngroup.lint.designer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class FixerTest {

    @Test
    void appendsASuppressionToTheLine() {
        assertEquals(
                "import os  # iglint: ignore[SCR102]\nx = 1\n",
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
        assertEquals("a\r\nb  # iglint: ignore[X1]", Fixer.withSuppression("a\r\nb   ", 2, "X1"));
        assertEquals("a  # iglint: ignore[X1]\r\nb", Fixer.withSuppression("a\r\nb", 1, "X1"));
    }

    @Test
    void anAlreadySuppressedCodeChangesNothing() {
        String text = "x  # iglint: ignore[SCR101]\n";

        assertEquals(text, Fixer.withSuppression(text, 1, "SCR101"));
    }

    @Test
    void aLineThatDoesNotExistIsNull() {
        assertNull(Fixer.withSuppression("x\n", 5, "SCR101"));
    }
}
