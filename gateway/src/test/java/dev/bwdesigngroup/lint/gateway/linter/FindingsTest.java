package dev.bwdesigngroup.lint.gateway.linter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.bwdesigngroup.lint.common.JsonStrings;
import dev.bwdesigngroup.lint.common.TextIndex;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import org.junit.jupiter.api.Test;

class FindingsTest {

    @Test
    void scriptFindingsNameTheirResourceAndOffsets() {
        String text = "\"\"\"doc\"\"\"\nimport os\n";
        Diagnostic d = LinterJson.parse(LinterJsonTest.REPORT).get(0);
        Diagnostic moved =
                new Diagnostic(
                        d.code(),
                        d.name(),
                        d.severity(),
                        d.message(),
                        d.filename(),
                        new Diagnostic.Position(2, 8),
                        new Diagnostic.Position(2, 10),
                        d.nodePath(),
                        d.fingerprint(),
                        d.fix(),
                        d.url());

        Finding f = Findings.of(moved, file -> new TextIndex(text));

        assertEquals("Demo", f.project());
        assertEquals("ignition", f.moduleId());
        assertEquals("script-python", f.typeId());
        assertEquals("inventory", f.resourcePath());
        assertEquals("code.py", f.dataKey());
        assertEquals(Severity.WARNING, f.severity());
        assertEquals(text.indexOf("os"), f.offset());
        assertEquals(2, f.length());
        assertEquals(
                "code may read the files: `open(p)` in projects/Demo/ignition/script-python/files/code.py:3",
                f.fix().unsafeReason());
        assertNull(f.embedded());
    }

    @Test
    void viewScriptFindingsCarryTheScriptTheyAreIn() {
        String view = "{\n  \"script\": \"\\tqty = 5\\n\\tprint qty\"\n}\n";
        int at = view.indexOf("qty");
        TextIndex index = new TextIndex(view);
        Diagnostic d =
                new Diagnostic(
                        "SCR103",
                        "unused-variable",
                        "warning",
                        "Local variable `qty` is assigned to but never used",
                        "projects/Demo/com.inductiveautomation.perspective/views/V/view.json",
                        new Diagnostic.Position(index.lineOf(at), index.columnOf(at)),
                        new Diagnostic.Position(index.lineOf(at), index.columnOf(at) + 3),
                        "root/Button@events.component.onActionPerformed",
                        "f1",
                        null,
                        null);

        Finding f = Findings.of(d, file -> index, file -> new JsonStrings(view));

        assertNotNull(f.embedded());
        assertEquals("\tqty = 5\n\tprint qty", f.embedded().text());
        assertEquals(1, f.embedded().offset());
        assertEquals(3, f.embedded().length());
        assertEquals("views", f.typeId());
    }

    @Test
    void propertyValuesCarryNoScript() {
        String view = "{\"classes\": \"text-secondary\"}";
        TextIndex index = new TextIndex(view);
        int at = view.indexOf("text-");
        Diagnostic d =
                new Diagnostic(
                        "STYLE001",
                        "unknown-style-class",
                        "warning",
                        "Style class `text-secondary` does not exist",
                        "projects/Demo/com.inductiveautomation.perspective/views/V/view.json",
                        new Diagnostic.Position(1, index.columnOf(at)),
                        new Diagnostic.Position(1, index.columnOf(at) + 14),
                        "root.props.style.classes",
                        "f2",
                        null,
                        null);

        assertNull(Findings.of(d, file -> index, file -> new JsonStrings(view)).embedded());
    }

    @Test
    void withoutTheFileTextOffsetsAreUnknown() {
        Diagnostic d = LinterJson.parse(LinterJsonTest.REPORT).get(1);

        Finding f = Findings.of(d, file -> null);

        assertEquals(-1, f.offset());
        assertEquals(9, f.line());
    }
}
