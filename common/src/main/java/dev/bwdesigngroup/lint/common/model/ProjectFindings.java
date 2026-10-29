package dev.bwdesigngroup.lint.common.model;

import java.util.List;

/**
 * The findings of a project as saved on the gateway.
 *
 * @param revision increases every time the gateway lints the project again
 * @param checkedAt epoch milliseconds of the check
 * @param durationMs how long the linter ran
 * @param error why the check failed (configuration error, linter unavailable), or null
 */
public record ProjectFindings(
        String project,
        long revision,
        long checkedAt,
        long durationMs,
        List<Finding> findings,
        String error) {

    public static ProjectFindings failed(String project, long revision, String error) {
        return new ProjectFindings(
                project, revision, System.currentTimeMillis(), 0, List.of(), error);
    }
}
