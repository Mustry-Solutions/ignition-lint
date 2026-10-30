package dev.bwdesigngroup.lint.common.model;

/**
 * One finding of the linter, located in a resource the Designer knows.
 *
 * <p>{@code file} is the path the linter printed, relative to the gateway data directory ({@code
 * projects/<project>/<module>/<type>/<path>/<data file>}, or {@code config/resources/...} for
 * gateway resources). {@code moduleId}, {@code typeId}, {@code resourcePath} and {@code dataKey}
 * name the resource and its data file; they are null for a file that is not part of a resource.
 *
 * <p>{@code line} and {@code column} are 1-based as the linter prints them (columns count
 * characters). {@code offset} and {@code length} are the same range in Java {@code char}s of the
 * file's text, -1 when the text was not available.
 *
 * @param nodePath the linter's path of the element inside the resource ({@code
 *     root/Title.props.text@binding}, {@code general.audit}), or null
 * @param fingerprint stable across line moves; identifies the finding for a fix
 * @param embedded for a finding inside a script or expression stored as a JSON string (a view's
 *     event script, transform, binding expression), that string and the finding's range in it; null
 *     otherwise
 */
public record Finding(
        String code,
        String name,
        Severity severity,
        String message,
        String file,
        String project,
        String moduleId,
        String typeId,
        String resourcePath,
        String dataKey,
        int line,
        int column,
        int endLine,
        int endColumn,
        int offset,
        int length,
        String nodePath,
        String fingerprint,
        Fix fix,
        String url,
        Embedded embedded) {

    /**
     * A fix the linter can make.
     *
     * @param applicability {@code safe}, {@code unsafe} or {@code display-only}
     * @param unsafeReason why an unsafe fix may change behavior, or null
     */
    public record Fix(String applicability, String message, String unsafeReason) {
        public boolean isSafe() {
            return "safe".equals(applicability);
        }

        /** Whether the fix can be applied (safe or unsafe; display-only fixes are hints). */
        public boolean isApplicable() {
            return "safe".equals(applicability) || "unsafe".equals(applicability);
        }
    }

    /**
     * The script or expression a finding is in, as an editor shows it, and the finding's range in
     * it ({@code char}s).
     */
    public record Embedded(String text, int offset, int length) {}

    public Category category() {
        return Category.ofCode(code);
    }

    public boolean isFixable() {
        return fix != null && fix.isApplicable();
    }

    public boolean hasSafeFix() {
        return fix != null && fix.isSafe();
    }

    /** Whether this finding belongs to a project resource (not a gateway resource). */
    public boolean isProjectResource() {
        return project != null && moduleId != null && typeId != null;
    }
}
