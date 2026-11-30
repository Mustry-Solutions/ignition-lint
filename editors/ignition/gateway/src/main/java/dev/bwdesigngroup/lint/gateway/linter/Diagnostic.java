package dev.bwdesigngroup.lint.gateway.linter;

import java.util.List;

/**
 * One entry of the linter's {@code --output-format json} report, as printed. Positions are 1-based;
 * columns count characters.
 */
public record Diagnostic(
        String code,
        String name,
        String severity,
        String message,
        String filename,
        Position location,
        Position endLocation,
        String nodePath,
        String fingerprint,
        Fix fix,
        String url) {

    public record Position(int row, int column) {}

    /**
     * An edit of the fix. Edits in the diagnostic's own file carry {@code location} and {@code
     * endLocation}; edits in other files carry byte offsets instead.
     */
    public record Edit(
            String filename,
            String content,
            Position location,
            Position endLocation,
            Integer offset,
            Integer endOffset) {}

    public record UnsafeReason(String message, String what, String filename, Position location) {}

    public record Fix(
            String applicability, String message, List<Edit> edits, UnsafeReason unsafeReason) {}
}
