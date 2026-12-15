package org.ignitionlint.gateway.linter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Puts the linter where the gateway can run it: the bundled build for this platform, unpacked once
 * per linter version under the module's data folder, or a binary named by the {@code
 * ignition-lint.binary} system property.
 */
public final class LinterInstaller {
    static final String RESOURCE_DIR = "/org/ignitionlint/gateway/linter/";
    private static final String[] NOTICES = {"LICENSE-MIT", "LICENSE-APACHE", "NOTICE"};

    /**
     * @param platform the bundled build's platform id, or {@code custom} for an override
     * @param version the bundled linter version, or null for an override
     */
    public record Installed(Path executable, String platform, String version) {}

    private LinterInstaller() {}

    /** The bundled linter version (the {@code version} of {@code linter.properties}). */
    public static String bundledVersion() {
        return bundledProperty("version");
    }

    /** The build's Ignition line if the running gateway has no release version. */
    public static String bundledTarget() {
        return bundledProperty("ignitionTarget");
    }

    private static String bundledProperty(String key) {
        try (InputStream in =
                LinterInstaller.class.getResourceAsStream(RESOURCE_DIR + "linter.properties")) {
            if (in == null) {
                return null;
            }
            Properties p = new Properties();
            p.load(in);
            return p.getProperty(key);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * @param binDir where bundled builds are unpacked, one folder per version and platform
     * @param override a path from the system property, or null/blank for the bundled build
     */
    public static Installed install(Path binDir, String override, Platform platform)
            throws LinterUnavailableException {
        if (override != null && !override.isBlank()) {
            Path custom = Path.of(override.trim());
            if (!Files.isRegularFile(custom)) {
                throw new LinterUnavailableException(
                        "The linter set by -Dignition-lint.binary does not exist: " + custom);
            }
            return new Installed(custom, "custom", null);
        }
        if (platform == null) {
            throw new LinterUnavailableException(
                    "No bundled linter for "
                            + System.getProperty("os.name")
                            + " "
                            + System.getProperty("os.arch")
                            + ". Install ignition-lint on the gateway and set -Dignition-lint.binary to it.");
        }
        String version = bundledVersion();
        if (version == null) {
            throw new LinterUnavailableException("The module was built without a bundled linter.");
        }
        Path dir = binDir.resolve(version).resolve(platform.id());
        Path executable = dir.resolve(platform.executable());
        Path marker = dir.resolve(".complete");
        if (Files.isRegularFile(executable) && Files.isRegularFile(marker)) {
            return new Installed(executable, platform.id(), version);
        }
        try (InputStream archive =
                LinterInstaller.class.getResourceAsStream(RESOURCE_DIR + platform.archiveName())) {
            if (archive == null) {
                throw new LinterUnavailableException(
                        "The module jar has no " + platform.archiveName() + ".");
            }
            Set<String> wanted = new LinkedHashSet<>();
            String folder = platform.archiveFolder() + "/";
            wanted.add(folder + platform.executable());
            for (String notice : NOTICES) {
                wanted.add(folder + notice);
            }
            Map<String, byte[]> files = ArchiveExtractor.read(archive, platform.isZip(), wanted);
            byte[] binary = files.get(folder + platform.executable());
            if (binary == null) {
                throw new LinterUnavailableException(
                        platform.archiveName() + " has no " + platform.executable() + ".");
            }
            Files.createDirectories(dir);
            for (String notice : NOTICES) {
                byte[] text = files.get(folder + notice);
                if (text != null) {
                    Files.write(dir.resolve(notice), text);
                }
            }
            writeExecutable(executable, binary);
            Files.writeString(marker, version);
            return new Installed(executable, platform.id(), version);
        } catch (IOException e) {
            throw new LinterUnavailableException(
                    "Could not unpack the linter into " + dir + ": " + e.getMessage(), e);
        }
    }

    private static void writeExecutable(Path executable, byte[] binary) throws IOException {
        Path temp = Files.createTempFile(executable.getParent(), ".linter", ".tmp");
        try {
            Files.write(temp, binary);
            try {
                Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rwxr-xr-x"));
            } catch (UnsupportedOperationException e) {
                // Windows: executability comes from the .exe extension
                temp.toFile().setExecutable(true);
            }
            try {
                Files.move(
                        temp,
                        executable,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, executable, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
