package dev.bwdesigngroup.lint.common;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The linter's path of an element of a Perspective view, parsed:
 *
 * <ul>
 *   <li>{@code root/Header/Title}: a component, by its {@code meta.name} chain;
 *   <li>{@code view}: the view itself;
 *   <li>{@code root/Title.props.text}, {@code view.params.line}: a property of either;
 *   <li>{@code ...@binding}, {@code ...@binding.transforms[0]}, {@code ...@onChange}: a property's
 *       binding, one of its transforms, its change script;
 *   <li>{@code root/Save@events.component.onActionPerformed[1]}: an event action;
 *   <li>{@code root@messageHandlers.line-changed}, {@code root@customMethods.describe}, {@code
 *       root/Alarms@extensionFunctions.filterAlarm}: component scripts.
 * </ul>
 *
 * @param owner {@code view} or the component path
 * @param property the property path ({@code props.text}), or null
 * @param element what follows {@code @}, or null
 */
public record ViewNodePath(String owner, String property, String element) {
    private static final Pattern TRANSFORM = Pattern.compile("^binding\\.transforms\\[(\\d+)]");
    private static final Pattern EVENT =
            Pattern.compile("^events\\.([^.\\[]+)\\.([^\\[]+)(?:\\[(\\d+)])?$");

    /** Parses a node path; returns null for null or empty input. */
    public static ViewNodePath parse(String nodePath) {
        if (nodePath == null || nodePath.isEmpty()) {
            return null;
        }
        String base = nodePath;
        String element = null;
        int at = nodePath.indexOf('@');
        if (at >= 0) {
            base = nodePath.substring(0, at);
            element = nodePath.substring(at + 1);
            if (element.isEmpty()) {
                element = null;
            }
        }
        // Component names cannot contain '.', so the first '.' starts the property path.
        int dot = base.indexOf('.');
        String owner = dot < 0 ? base : base.substring(0, dot);
        String property = dot < 0 ? null : base.substring(dot + 1);
        if (property != null && property.isEmpty()) {
            property = null;
        }
        return new ViewNodePath(owner, property, element);
    }

    public boolean isView() {
        return "view".equals(owner);
    }

    /** The component's name chain, root first; empty for the view itself. */
    public List<String> componentNames() {
        if (isView() || owner.isEmpty()) {
            return List.of();
        }
        return Arrays.asList(owner.split("/"));
    }

    /** {@code owner.property}, the path Perspective's editors name a property by. */
    public String propertyLocation() {
        return property == null ? owner : owner + "." + property;
    }

    /** The property's scope ({@code props}, {@code custom}, {@code meta}, ...), or null. */
    public String propertyScope() {
        if (property == null) {
            return null;
        }
        int end = 0;
        while (end < property.length()
                && property.charAt(end) != '.'
                && property.charAt(end) != '[') {
            end++;
        }
        return property.substring(0, end);
    }

    /** The property path below its scope ({@code text} for {@code props.text}), or null. */
    public String propertyInScope() {
        String scope = propertyScope();
        if (scope == null || property.length() <= scope.length() + 1) {
            return null;
        }
        return property.substring(scope.length() + 1);
    }

    public boolean isBinding() {
        return element != null && (element.equals("binding") || element.startsWith("binding."));
    }

    /** The index of a binding transform, or -1. */
    public int transformIndex() {
        if (element == null) {
            return -1;
        }
        Matcher m = TRANSFORM.matcher(element);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    public boolean isChangeScript() {
        return "onChange".equals(element);
    }

    public boolean isEvent() {
        return element != null && EVENT.matcher(element).matches();
    }

    /** {@code component}, {@code dom} or {@code system} for an event action, else null. */
    public String eventCategory() {
        Matcher m = element == null ? null : EVENT.matcher(element);
        return m != null && m.matches() ? m.group(1) : null;
    }

    /** The event's name ({@code onActionPerformed}), or null. */
    public String eventName() {
        Matcher m = element == null ? null : EVENT.matcher(element);
        return m != null && m.matches() ? m.group(2) : null;
    }

    /** The index of the action in the event's list, or -1 when the event holds one action. */
    public int eventActionIndex() {
        Matcher m = element == null ? null : EVENT.matcher(element);
        return m != null && m.matches() && m.group(3) != null ? Integer.parseInt(m.group(3)) : -1;
    }

    /** The message type of a message handler, or null. */
    public String messageHandler() {
        return scriptName("messageHandlers.");
    }

    /** The name of a custom method, or null. */
    public String customMethod() {
        return scriptName("customMethods.");
    }

    /** The name of an extension function, or null. */
    public String extensionFunction() {
        return scriptName("extensionFunctions.");
    }

    private String scriptName(String prefix) {
        if (element == null || !element.startsWith(prefix)) {
            return null;
        }
        String name = element.substring(prefix.length());
        return name.isEmpty() ? null : name;
    }
}
