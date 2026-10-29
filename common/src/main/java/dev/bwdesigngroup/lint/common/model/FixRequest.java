package dev.bwdesigngroup.lint.common.model;

/**
 * Apply fixes to one file of a project.
 *
 * @param file path relative to the project folder
 * @param text the file's current text in the Designer
 * @param fingerprint the finding to fix, or null for every safe fix of the file
 */
public record FixRequest(String project, String file, String text, String fingerprint) {}
