package dev.bwdesigngroup.lint.designer.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.TestFindings;
import org.junit.jupiter.api.Test;

class LocationsTest {

    @Test
    void libraryScriptsAreNamedByModulePath() {
        assertEquals(
                "general.audit",
                Locations.resource(
                        TestFindings.script("SCR101", Severity.ERROR, "general/audit", 3, 0, 1)));
    }

    @Test
    void viewFindingsNameTheComponentAndProperty() {
        var f =
                TestFindings.view(
                        "BIND004", "Line/Overview", "root/Clock.props.text@binding", null);

        assertEquals("Line/Overview", Locations.resource(f));
        assertEquals("root/Clock.props.text@binding", Locations.element(f));
    }
}
