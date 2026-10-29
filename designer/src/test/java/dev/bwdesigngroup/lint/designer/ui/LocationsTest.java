package dev.bwdesigngroup.lint.designer.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.TestFindings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class LocationsTest {

    @BeforeAll
    static void strings() {
        I18n.register();
    }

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
        assertEquals("Clock \u203a props.text binding", Locations.element(f));
    }

    @Test
    void viewElementsReadAsTheDesignerNamesThem() {
        assertEquals(
                "Total \u203a props.text transform 1",
                element("root/Total.props.text@binding.transforms[0]"));
        assertEquals(
                "Save \u203a onActionPerformed",
                element("root/Form/Save@events.component.onActionPerformed"));
        assertEquals("Save \u203a onClick, action 2", element("root/Save@events.dom.onClick[1]"));
        assertEquals(
                "root \u203a message handler line-changed",
                element("root@messageHandlers.line-changed"));
        assertEquals(
                "Alarms \u203a filterAlarm()",
                element("root/Alarms@extensionFunctions.filterAlarm"));
        assertEquals("view \u203a custom.unusedFlag", element("view.custom.unusedFlag"));
        assertEquals("view \u203a params.line change script", element("view.params.line@onChange"));
        assertEquals("Logo", element("root/Logo"));
    }

    private static String element(String nodePath) {
        return Locations.element(TestFindings.view("VIEW015", "Line/Overview", nodePath, null));
    }
}
