package dev.bwdesigngroup.lint.gateway.linter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class PlatformTest {

    @Test
    void detectsTheBundledBuilds() {
        assertEquals(Platform.LINUX_X64, Platform.detect("Linux", "amd64"));
        assertEquals(Platform.LINUX_ARM64, Platform.detect("Linux", "aarch64"));
        assertEquals(Platform.MACOS, Platform.detect("Mac OS X", "aarch64"));
        assertEquals(Platform.MACOS, Platform.detect("Mac OS X", "x86_64"));
        assertEquals(Platform.WINDOWS_X64, Platform.detect("Windows Server 2022", "amd64"));
    }

    @Test
    void othersHaveNone() {
        assertNull(Platform.detect("Linux", "ppc64le"));
        assertNull(Platform.detect("Windows 11", "aarch64"));
        assertNull(Platform.detect("FreeBSD", "amd64"));
    }

    @Test
    void archiveNamesMatchTheRelease() {
        assertEquals("iglint-windows-x64.zip", Platform.WINDOWS_X64.archiveName());
        assertEquals("iglint-linux-arm64.tar.gz", Platform.LINUX_ARM64.archiveName());
        assertEquals("iglint.exe", Platform.WINDOWS_X64.executable());
    }
}
