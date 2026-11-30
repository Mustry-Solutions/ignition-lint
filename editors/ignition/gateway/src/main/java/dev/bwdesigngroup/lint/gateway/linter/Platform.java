package dev.bwdesigngroup.lint.gateway.linter;

import java.util.Locale;

/** The linter builds the gateway jar carries, and which one fits the running JVM. */
public enum Platform {
    LINUX_X64("linux-x64", "tar.gz", "iglint"),
    LINUX_ARM64("linux-arm64", "tar.gz", "iglint"),
    MACOS("macos", "tar.gz", "iglint"),
    WINDOWS_X64("windows-x64", "zip", "iglint.exe");

    private final String id;
    private final String extension;
    private final String executable;

    Platform(String id, String extension, String executable) {
        this.id = id;
        this.extension = extension;
        this.executable = executable;
    }

    public String id() {
        return id;
    }

    /** The archive's name in the release and in the gateway jar. */
    public String archiveName() {
        return "iglint-" + id + "." + extension;
    }

    /** The folder inside the archive that holds the binary. */
    public String archiveFolder() {
        return "iglint-" + id;
    }

    public String executable() {
        return executable;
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
