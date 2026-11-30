package dev.bwdesigngroup.lint.common.model;

import java.util.List;

/** Lint files of a project with the given text instead of what the gateway saved. */
public record LintRequest(String project, List<FileText> files) {}
