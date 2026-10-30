package dev.bwdesigngroup.lint.designer.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.TestFindings;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlacementTest {
    private static final String LINTED = "import os\n\ndef f():\n\treturn x\n";

    private static Finding at(String text, String word) {
        int offset = text.indexOf(word);
        return TestFindings.script("SCR101", Severity.ERROR, "a", 1, offset, word.length());
    }

    private static String covered(String now, Placement.Placed p) {
        return now.substring(p.start(), p.end());
    }

    @Test
    void findingsBeforeAnEditStay() {
        String now = LINTED + "y = 1\n";

        List<Placement.Placed> placed = Placement.byShift(List.of(at(LINTED, "os")), LINTED, now);

        assertEquals("os", covered(now, placed.get(0)));
    }

    @Test
    void findingsAfterAnEditMove() {
        String now = "# header\n" + LINTED;

        List<Placement.Placed> placed = Placement.byShift(List.of(at(LINTED, "x")), LINTED, now);

        assertEquals("x", covered(now, placed.get(0)));
    }

    @Test
    void findingsInTheEditedRegionWaitForTheNextLint() {
        String now = LINTED.replace("return x", "return xy");

        assertTrue(Placement.byShift(List.of(at(LINTED, "x\n")), LINTED, now).isEmpty());
    }

    @Test
    void aStoredBodyLinesUpWithAnEditorThatAddsTheDefLine() {
        // A view's event script is stored as the body; its editor shows the def line too.
        String stored = "\tqty = 5\n\tsystem.perspective.openPopup('d', 'Inventory/Detial')";
        String editor =
                "def runAction(self, event):\n    qty = 5\n    system.perspective.openPopup('d', 'Inventory/Detial')";

        List<Placement.Placed> placed =
                Placement.byLines(
                        List.of(
                                new Placement.Anchor(
                                        at(stored, "qty"),
                                        stored,
                                        stored.indexOf("qty"),
                                        stored.indexOf("qty") + 3),
                                new Placement.Anchor(
                                        at(stored, "'Inventory"),
                                        stored,
                                        stored.indexOf("'Inventory"),
                                        stored.indexOf("'Inventory") + 18)),
                        editor);

        assertEquals("qty", covered(editor, placed.get(0)));
        assertEquals("'Inventory/Detial'", covered(editor, placed.get(1)));
    }

    @Test
    void aStoredFileLinesUpWithAnEditorThatShowsOnlyTheBody() {
        // A gateway event script is stored with its def line; its editor shows the body.
        String file =
                "def onStartup():\n\tlogger = system.util.getLogger('x')\n\tstarted = now()\n";
        String editor = "logger = system.util.getLogger('x')\nstarted = now()\n";
        int offset = file.indexOf("started");

        List<Placement.Placed> placed =
                Placement.byLines(
                        List.of(
                                new Placement.Anchor(
                                        at(file, "started"), file, offset, offset + 7)),
                        editor);

        assertEquals("started", covered(editor, placed.get(0)));
    }

    @Test
    void unrelatedTextDoesNotLineUp() {
        assertNull(LineAlignment.of("a = 1\nb = 2\nc = 3", "print 'hello'\nx = y"));
    }

    @Test
    void anEmptyRangeCoversOneCharacter() {
        Placement.Placed p = Placement.clamped(null, 3, 3, "abcdef");

        assertEquals(1, p.end() - p.start());
    }
}
