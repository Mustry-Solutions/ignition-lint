package dev.bwdesigngroup.lint.common.model;

/**
 * The text of a file after fixing it.
 *
 * @param text the new text, or null when nothing changed
 * @param applied how many fixes were applied
 * @param error why the fix was not applied (the finding is gone, the fix edits another file), or
 *     null
 */
public record FixResult(String text, int applied, String error) {}
