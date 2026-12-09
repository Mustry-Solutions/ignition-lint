package org.ignitionlint.gateway.linter;

import java.util.Locale;
import org.ignitionlint.common.IgnitionLintConstants;

/** The linter builds the gateway jar carries, and which one fits the running JVM. */
public enum Platform {
    LINUX_X64("linux-x64", "tar.gz", ""),
    LINUX_ARM64("linux-arm64", "tar.gz", ""),
    MACOS("macos", "tar.gz", ""),
    WINDOWS_X64("windows-x64", "zip", ".exe");

    private final String id;
    private final String extension;
    private final String executableSuffix;

    Platform(String id, String extension, String executableSuffix) {
        this.id = id;
        this.extension = extension;
        this.executableSuffix = executableSuffix;
    }

    public String id() {
        return id;
    }

    /** The archive's name in the release and in the gateway jar. */
    public String archiveName() {
        return IgnitionLintConstants.LINTER_NAME + "-" + id + "." + extension;
    }

    /** The folder inside the archive that holds the binary. */
    public String archiveFolder() {
        return IgnitionLintConstants.LINTER_NAME + "-" + id;
    }

    public String executable() {
        return IgnitionLintConstants.LINTER_NAME + executableSuffix;
    }

    public boolean isZip() {
        return "zip".equals(extension);
    }

    /** The build for an {@code os.name} and {@code os.arch}, or null when none is bundled. */
    public static Platform detect(String osName, String osArch) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        String arch = osArch == null ? "" : osArch.toLowerCase(Locale.ROOT);
        boolean x64 = arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64");
        boolean arm64 = arch.equals("aarch64") || arch.equals("arm64");
        if (os.startsWith("mac") || os.startsWith("darwin")) {
            // One universal binary for Intel and Apple silicon.
            return x64 || arm64 ? MACOS : null;
        }
        if (os.startsWith("windows")) {
            return x64 ? WINDOWS_X64 : null;
        }
        if (os.startsWith("linux")) {
            if (x64) {
                return LINUX_X64;
            }
            return arm64 ? LINUX_ARM64 : null;
        }
        return null;
    }

    public static Platform current() {
        return detect(System.getProperty("os.name"), System.getProperty("os.arch"));
    }
}
