package dev.bwdesigngroup.lint.designer.ui;

import dev.bwdesigngroup.lint.common.ViewNodePath;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.designer.I18n;
import java.util.List;
import java.util.Map;

/** How a finding's place reads in the Problems list: the resource, then the element in it. */
public final class Locations {
    static final String SCRIPT_MODULE = "ignition";
    static final String LIBRARY_TYPE = "script-python";
    static final String PERSPECTIVE = "com.inductiveautomation.perspective";
    static final String VIEWS = "views";

    /** Project Browser names of resource types, by {@code module/type}. */
    private static final Map<String, String> TYPE_NAMES =
            Map.ofEntries(
                    Map.entry("ignition/startup", "Gateway Events/Startup"),
                    Map.entry("ignition/shutdown", "Gateway Events/Shutdown"),
                    Map.entry("ignition/update", "Gateway Events/Update"),
                    Map.entry("ignition/timer", "Gateway Events/Timer"),
                    Map.entry("ignition/tag-change", "Gateway Events/Tag Change"),
                    Map.entry("ignition/scheduled", "Gateway Events/Scheduled"),
                    Map.entry("ignition/message", "Gateway Events/Message"),
                    Map.entry("ignition/named-query", "Named Queries"),
                    Map.entry(PERSPECTIVE + "/page-config", "Page Configuration"),
                    Map.entry(PERSPECTIVE + "/session-props", "Session Properties"),
                    Map.entry(PERSPECTIVE + "/style-classes", "Styles"),
                    Map.entry(PERSPECTIVE + "/startup", "Session Events/Startup"),
                    Map.entry(PERSPECTIVE + "/shutdown", "Session Events/Shutdown"),
                    Map.entry(PERSPECTIVE + "/page-startup", "Session Events/Page Startup"),
                    Map.entry(PERSPECTIVE + "/key-event", "Session Events/Keystroke"),
                    Map.entry(PERSPECTIVE + "/message", "Session Events/Message"),
                    Map.entry(PERSPECTIVE + "/barcode", "Session Events/Barcode"),
                    Map.entry(PERSPECTIVE + "/bluetooth", "Session Events/Bluetooth"),
                    Map.entry(PERSPECTIVE + "/nfc-scan", "Session Events/NFC"),
                    Map.entry(PERSPECTIVE + "/accelerometer", "Session Events/Accelerometer"),
                    Map.entry(
                            PERSPECTIVE + "/auth-challenge",
                            "Session Events/Authentication Challenge"),
                    Map.entry(
                            PERSPECTIVE + "/form-submission-handler",
                            "Gateway Events/Form Submission"));

    private Locations() {}

    /** Whether the finding is in a project library script. */
    public static boolean isLibraryScript(Finding f) {
        return SCRIPT_MODULE.equals(f.moduleId()) && LIBRARY_TYPE.equals(f.typeId());
    }

    /** Whether the finding is in a Perspective view. */
    public static boolean isView(Finding f) {
        return PERSPECTIVE.equals(f.moduleId()) && VIEWS.equals(f.typeId());
    }

    /** Whether the finding's file is a script ({@code .py}). */
    public static boolean isScriptFile(Finding f) {
        return f.dataKey() != null && f.dataKey().endsWith(".py");
    }

    /**
     * The resource as the Designer names it: a library script by its module path ({@code
     * general.audit}), a view by its path, anything else by its Project Browser folder and path
     * ({@code Gateway Events/Timer/poll}), or its type and path for types without a known name.
     */
    public static String resource(Finding f) {
        if (!f.isProjectResource()) {
            return f.file() == null ? "" : f.file();
        }
        String path = f.resourcePath() == null ? "" : f.resourcePath();
        if (isLibraryScript(f)) {
            return path.replace('/', '.');
        }
        if (isView(f)) {
            return path;
        }
        String type = TYPE_NAMES.getOrDefault(f.moduleId() + "/" + f.typeId(), f.typeId());
        return path.isEmpty() ? type : type + "/" + path;
    }

    /**
     * The element inside the resource: the line of a script, the component and what in it of a view
     * ({@code Details › onActionPerformed}), or the linter's node path.
     */
    public static String element(Finding f) {
        boolean script = isScriptFile(f);
        String node = f.nodePath();
        if (script || node == null || node.isEmpty() || isLibraryScript(f)) {
            return I18n.get("row.line", f.line());
        }
        if (isView(f)) {
            ViewNodePath path = ViewNodePath.parse(node);
            if (path != null) {
                return viewElement(path);
            }
        }
        return node;
    }

    /** The component by its name (the view as {@code view}), then the part of it. */
    static String viewElement(ViewNodePath p) {
        List<String> names = p.componentNames();
        String owner = names.isEmpty() ? p.owner() : names.get(names.size() - 1);
        String part = part(p);
        return part == null ? owner : owner + " \u203a " + part;
    }

    private static String part(ViewNodePath p) {
        if (p.isEvent()) {
            int action = p.eventActionIndex();
            return action < 0 ? p.eventName() : I18n.get("loc.action", p.eventName(), action + 1);
        }
        if (p.messageHandler() != null) {
            return I18n.get("loc.handler", p.messageHandler());
        }
        if (p.customMethod() != null) {
            return p.customMethod() + "()";
        }
        if (p.extensionFunction() != null) {
            return p.extensionFunction() + "()";
        }
        String property = p.property();
        if (property == null) {
            return null;
        }
        int transform = p.transformIndex();
        if (transform >= 0) {
            return I18n.get("loc.transform", property, transform + 1);
        }
        if (p.isBinding()) {
            return I18n.get("loc.binding", property);
        }
        if (p.isChangeScript()) {
            return I18n.get("loc.changeScript", property);
        }
        return property;
    }

    /** {@code resource · element}, or just the element when the resource goes without saying. */
    public static String describe(Finding f, boolean withResource) {
        String element = element(f);
        return withResource ? resource(f) + "  ·  " + element : element;
    }
}
