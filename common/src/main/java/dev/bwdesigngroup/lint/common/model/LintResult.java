package dev.bwdesigngroup.lint.common.model;

import java.util.List;

/**
 * Findings of the files of a {@link LintRequest}.
 *
 * @param error why the request failed as a whole, or null
 */
public record LintResult(List<FileFindings> files, String error) {

    /**
     * @param file as in {@link FileText#file()}
     * @param error why this file could not be linted, or null
     */
    public record FileFindings(String file, List<Finding> findings, String error) {}
}
