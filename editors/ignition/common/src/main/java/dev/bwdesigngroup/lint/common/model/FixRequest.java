package dev.bwdesigngroup.lint.common.model;

import java.util.List;

/**
 * Apply fixes to one file of a project.
 *
 * @param file path relative to the project folder
 * @param text the file's current text in the Designer
 * @param targets the findings to fix, in order; each fix is computed on the text the previous ones
 *     left
 */
public record FixRequest(String project, String file, String text, List<Target> targets) {

    /**
     * One finding to fix. The fingerprint names it; the position (1-based line and column in the
     * request's text, 0 when unknown) picks between findings that share a fingerprint, which the
     * linter gives identical problems on different lines.
     */
    public record Target(String fingerprint, int line, int column) {}
}
