package dev.bwdesigngroup.lint.gateway.linter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class LinterJsonTest {
    static final String REPORT =
            """
            [
              {
                "code": "SCR102",
                "name": "unused-import",
                "severity": "warning",
                "message": "`os` imported but unused",
                "filename": "projects/Demo/ignition/script-python/inventory/code.py",
                "location": {"row": 5, "column": 8},
                "end_location": {"row": 5, "column": 10},
                "node_path": "inventory",
                "fingerprint": "abc123",
                "fix": {
                  "applicability": "unsafe",
                  "message": "Remove unused import `os`",
                  "edits": [
                    {
                      "filename": "projects/Demo/ignition/script-python/inventory/code.py",
                      "content": "",
                      "location": {"row": 5, "column": 1},
                      "end_location": {"row": 6, "column": 1}
                    }
                  ],
                  "unsafe_reason": {
                    "message": "code may read the files",
                    "what": "open(p)",
                    "filename": "projects/Demo/ignition/script-python/files/code.py",
                    "location": {"row": 3, "column": 5}
                  }
                },
                "url": "https://example/SCR102.md"
              },
              {
                "code": "SCR101",
                "name": "undefined-name",
                "severity": "error",
                "message": "Undefined name `x`",
                "filename": "projects/Demo/ignition/script-python/inventory/code.py",
                "location": {"row": 9, "column": 10},
                "end_location": {"row": 9, "column": 11},
                "node_path": "inventory",
                "fingerprint": "def456",
                "fix": null,
                "url": "https://example/SCR101.md"
              }
            ]
            """;

    @Test
    void readsDiagnosticsAndFixes() {
        List<Diagnostic> ds = LinterJson.parse(REPORT);

        assertEquals(2, ds.size());
        Diagnostic d = ds.get(0);
        assertEquals("SCR102", d.code());
        assertEquals(new Diagnostic.Position(5, 8), d.location());
        assertEquals("unsafe", d.fix().applicability());
        assertEquals(new Diagnostic.Position(6, 1), d.fix().edits().get(0).endLocation());
        assertEquals("open(p)", d.fix().unsafeReason().what());
        assertNull(ds.get(1).fix());
    }

    @Test
    void anEmptyReportHasNoDiagnostics() {
        assertEquals(List.of(), LinterJson.parse("[]\n"));
    }

    @Test
    void anythingElseIsAnError() {
        assertThrows(IllegalArgumentException.class, () -> LinterJson.parse("Found 2 errors."));
        assertThrows(IllegalArgumentException.class, () -> LinterJson.parse("{}"));
    }
}
