package dev.bwdesigngroup.lint.designer.ui;

import dev.bwdesigngroup.lint.common.ViewNodePath;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.designer.I18n;
import java.util.List;

/** How a finding's place reads in the Problems list: the resource, then the element in it. */
public final class Locations {
    static final String SCRIPT_MODULE = "ignition";
    static final String LIBRARY_TYPE = "script-python";
    static final String PERSPECTIVE = "com.inductiveautomation.perspective";
    static final String VIEWS = "views";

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
     * general.audit}), a view by its path, anything else by its type and path.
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
        return path.isEmpty() ? f.typeId() : f.typeId() + "/" + path;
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
