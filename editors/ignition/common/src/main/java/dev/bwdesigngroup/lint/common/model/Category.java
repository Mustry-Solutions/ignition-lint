package dev.bwdesigngroup.lint.common.model;

/**
 * Rule categories, named by the prefix of the rule code ({@code SCR101} is a script rule). The
 * titles are the linter's own. Declaration order is the display order.
 */
public enum Category {
    SCR("Scripts"),
    BIND("Bindings and expressions"),
    REF("References"),
    VIEW("View structure"),
    NAME("Naming"),
    TAG("Tags and gateway"),
    STYLE("Styles"),
    PERF("Performance"),
    SEC("Security"),
    A11Y("Accessibility"),
    OTHER("Other");

    private final String title;

    Category(String title) {
        this.title = title;
    }

    public String title() {
        return title;
    }

    /**
     * The category of a rule code, from its prefix ({@code SCR101} to {@link #SCR}, {@code A11Y001}
     * to {@link #A11Y}): the prefix followed by the rule's number.
     */
    public static Category ofCode(String code) {
        if (code == null) {
            return OTHER;
        }
        String upper = code.toUpperCase(java.util.Locale.ROOT);
        for (Category c : values()) {
            String prefix = c.name();
            if (c != OTHER
                    && upper.startsWith(prefix)
                    && upper.length() > prefix.length()
                    && Character.isDigit(upper.charAt(prefix.length()))) {
                return c;
            }
        }
        return OTHER;
    }
}
