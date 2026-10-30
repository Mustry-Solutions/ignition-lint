package dev.bwdesigngroup.lint.gateway.linter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class ArchiveExtractorTest {

    @Test
    void readsWantedFilesFromATarGz() throws IOException {
        String longName = "iglint-linux-x64/" + "n".repeat(120) + ".txt";
        byte[] archive =
                tarGz(
                        Map.of(
                                "iglint-linux-x64/iglint",
                                "binary",
                                "iglint-linux-x64/NOTICE",
                                "notice",
                                longName,
                                "long"));

        Map<String, byte[]> out =
                ArchiveExtractor.read(
                        new ByteArrayInputStream(archive),
                        false,
                        Set.of("iglint-linux-x64/iglint", longName));

        assertEquals(2, out.size());
        assertArrayEquals(
                "binary".getBytes(StandardCharsets.UTF_8), out.get("iglint-linux-x64/iglint"));
        assertArrayEquals("long".getBytes(StandardCharsets.UTF_8), out.get(longName));
    }

    @Test
    void readsWantedFilesFromAZip() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("iglint-windows-x64/"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("iglint-windows-x64/iglint.exe"));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
        }

        Map<String, byte[]> out =
                ArchiveExtractor.read(
                        new ByteArrayInputStream(bytes.toByteArray()),
                        true,
                        Set.of("iglint-windows-x64/iglint.exe"));

        assertArrayEquals(new byte[] {1, 2, 3}, out.get("iglint-windows-x64/iglint.exe"));
    }

    /** A ustar archive, with a GNU long-name entry for names over 100 bytes. */
    private static byte[] tarGz(Map<String, String> files) throws IOException {
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        for (Map.Entry<String, String> e : files.entrySet()) {
            byte[] name = e.getKey().getBytes(StandardCharsets.UTF_8);
            if (name.length > 100) {
                byte[] data = (e.getKey() + "\0").getBytes(StandardCharsets.UTF_8);
                tar.write(header("././@LongLink", data.length, 'L'));
                writePadded(tar, data);
            }
            byte[] data = e.getValue().getBytes(StandardCharsets.UTF_8);
            tar.write(header(name.length > 100 ? "truncated" : e.getKey(), data.length, '0'));
            writePadded(tar, data);
        }
        tar.write(new byte[1024]);
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) {
            out.write(tar.toByteArray());
        }
        return gz.toByteArray();
    }

    private static byte[] header(String name, int size, char type) {
        byte[] h = new byte[512];
        byte[] n = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(n, 0, h, 0, Math.min(100, n.length));
        byte[] s = String.format("%011o", size).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(s, 0, h, 124, s.length);
        h[156] = (byte) type;
        return h;
    }

    private static void writePadded(ByteArrayOutputStream out, byte[] data) throws IOException {
        out.write(data);
        int pad = (512 - data.length % 512) % 512;
        out.write(new byte[pad]);
    }
}
