package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.common.BundleUtil;

/** The module's Designer strings ({@code designer.properties}, bundle prefix {@value #PREFIX}). */
public final class I18n {
    public static final String PREFIX = "ignitionlint";

    private I18n() {}

    /** Registers the bundle; the hook calls it once at startup. */
    public static void register() {
        BundleUtil.get().addBundle(PREFIX, I18n.class, "designer");
    }

    public static String get(String key, Object... args) {
        return BundleUtil.i18n(PREFIX + "." + key, args);
    }
}
