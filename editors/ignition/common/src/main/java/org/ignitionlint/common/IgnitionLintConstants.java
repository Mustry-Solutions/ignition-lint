package org.ignitionlint.common;

/** Identifiers shared by the gateway and Designer scopes. */
public final class IgnitionLintConstants {
    /** The module id this build was made with ({@code -PmoduleId}). */
    public static final String MODULE_ID = ModuleInfo.MODULE_ID;

    public static final String MODULE_NAME = "Ignition Lint";

    /** Logger names start with this, e.g. {@code IgnitionLint.Gateway.Service}. */
    public static final String LOGGER_PREFIX = "IgnitionLint";

    /** RPC package id of the Designer to gateway interface. */
    public static final String RPC_PACKAGE_ID = "ignition-lint";

    /** REST routes are mounted under {@code /data/ignition-lint/}. */
    public static final String MOUNT_PATH_ALIAS = "ignition-lint";

    /**
     * Push notification sent to every Designer when the saved findings of a project change. The
     * payload is {@code {"project": name, "revision": n}}.
     */
    public static final String PUSH_FINDINGS_CHANGED = "findings-changed";

    // The command name of the linter the gateway bundles: ignition-lint, or iglint for the
    // releases published under its former name. It names the release archives and the suppression
    // comments the Designer writes. The rest of the module says "the linter".
    public static final String LINTER_NAME = ModuleInfo.LINTER_NAME;

    /** Gateway system property naming a linter binary to use instead of the bundled one. */
    public static final String BINARY_PROPERTY = "ignition-lint.binary";

    private IgnitionLintConstants() {}
}
