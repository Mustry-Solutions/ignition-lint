package dev.bwdesigngroup.lint.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ViewNodePathTest {

    @Test
    void component() {
        ViewNodePath p = ViewNodePath.parse("root/Header/Title");

        assertEquals(List.of("root", "Header", "Title"), p.componentNames());
        assertNull(p.property());
        assertNull(p.element());
    }

    @Test
    void propertyOfAComponent() {
        ViewNodePath p = ViewNodePath.parse("Root/HistoryTable.props.columns[1].style.classes");

        assertEquals("Root/HistoryTable", p.owner());
        assertEquals("props", p.propertyScope());
        assertEquals("columns[1].style.classes", p.propertyInScope());
    }

    @Test
    void bindingTransform() {
        ViewNodePath p = ViewNodePath.parse("root/Table.props.data@binding.transforms[2]");

        assertTrue(p.isBinding());
        assertEquals(2, p.transformIndex());
        assertEquals("root/Table.props.data", p.propertyLocation());
    }

    @Test
    void viewLevelBindingAndChangeScript() {
        assertTrue(ViewNodePath.parse("view.custom.data@binding.struct.polling").isBinding());
        ViewNodePath change = ViewNodePath.parse("view.custom.total@onChange");

        assertTrue(change.isView());
        assertTrue(change.isChangeScript());
        assertEquals(List.of(), change.componentNames());
    }

    @Test
    void eventActions() {
        ViewNodePath one = ViewNodePath.parse("root/Save@events.component.onActionPerformed");
        ViewNodePath second = ViewNodePath.parse("root/Save@events.dom.onClick[1]");

        assertEquals("component", one.eventCategory());
        assertEquals("onActionPerformed", one.eventName());
        assertEquals(-1, one.eventActionIndex());
        assertEquals("dom", second.eventCategory());
        assertEquals(1, second.eventActionIndex());
        assertFalse(one.isBinding());
    }

    @Test
    void componentScripts() {
        assertEquals(
                "line-changed",
                ViewNodePath.parse("root@messageHandlers.line-changed").messageHandler());
        assertEquals("describe", ViewNodePath.parse("root@customMethods.describe").customMethod());
        assertEquals(
                "filterAlarm",
                ViewNodePath.parse("root/Alarms@extensionFunctions.filterAlarm")
                        .extensionFunction());
    }

    @Test
    void emptyIsNull() {
        assertNull(ViewNodePath.parse(""));
        assertNull(ViewNodePath.parse(null));
    }
}
