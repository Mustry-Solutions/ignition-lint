package dev.bwdesigngroup.lint.common.model;

/**
 * The text of one project file as the Designer has it (unsaved edits included).
 *
 * @param file path relative to the project folder, e.g. {@code
 *     ignition/script-python/general/audit/code.py}
 */
public record FileText(String file, String text) {}
