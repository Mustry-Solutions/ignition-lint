package dev.bwdesigngroup.lint.common.model;

/**
 * Whether the gateway can run the linter.
 *
 * @param available false when no linter binary runs on this gateway
 * @param version the linter's {@code --version} output, e.g. {@code iglint 0.1.0}
 * @param platform the bundled build in use ({@code linux-x64}, ...) or {@code custom}
 * @param reason why the linter is unavailable, or null
 */
public record LinterStatus(
        boolean available, String version, String platform, String moduleVersion, String reason) {}
