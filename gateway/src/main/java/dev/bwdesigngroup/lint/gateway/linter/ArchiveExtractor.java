package dev.bwdesigngroup.lint.gateway.linter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads named files out of a {@code .tar.gz} or {@code .zip} release archive. Only regular files
 * whose path is in the wanted set are returned; the tar reader understands the ustar prefix field
 * and GNU long names, which is all the linter's archives use.
 */
public final class ArchiveExtractor {
    private static final int BLOCK = 512;

    private ArchiveExtractor() {}

    /** Wanted entry path to its bytes, for the wanted entries present in the archive. */
    public static Map<String, byte[]> read(InputStream archive, boolean zip, Set<String> wanted)
            throws IOException {
        return zip ? readZip(archive, wanted) : readTarGz(archive, wanted);
    }

    private static Map<String, byte[]> readZip(InputStream in, Set<String> wanted)
            throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = normalize(entry.getName());
                if (!entry.isDirectory() && wanted.contains(name)) {
                    out.put(name, zip.readAllBytes());
                }
            }
        }
        return out;
    }

    private static Map<String, byte[]> readTarGz(InputStream in, Set<String> wanted)
            throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (InputStream tar = new GZIPInputStream(in)) {
            byte[] header = new byte[BLOCK];
            String longName = null;
            while (readFully(tar, header)) {
                if (isZeroBlock(header)) {
                    break;
                }
                String name = field(header, 0, 100);
                String prefix = field(header, 345, 155);
                long size = octal(header, 124, 12);
                char type = (char) header[156];
                if (longName != null) {
                    name = longName;
                    longName = null;
                } else if (!prefix.isEmpty()) {
                    name = prefix + "/" + name;
                }
                byte[] data = readEntry(tar, size);
                if (type == 'L') {
                    longName = new String(data, StandardCharsets.UTF_8).replace("\0", "");
                    continue;
                }
                String normalized = normalize(name);
                if ((type == '0' || type == '\0') && wanted.contains(normalized)) {
                    out.put(normalized, data);
                }
            }
        }
        return out;
    }

    private static byte[] readEntry(InputStream tar, long size) throws IOException {
        if (size < 0 || size > Integer.MAX_VALUE - BLOCK) {
            throw new IOException("tar entry too large: " + size);
        }
        ByteArrayOutputStream data = new ByteArrayOutputStream((int) Math.min(size, 1 << 20));
        byte[] buffer = new byte[8192];
        long left = size;
        while (left > 0) {
            int n = tar.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (n < 0) {
                throw new IOException("truncated tar entry");
            }
            data.write(buffer, 0, n);
            left -= n;
        }
        tar.skipNBytes((BLOCK - (size % BLOCK)) % BLOCK);
        return data.toByteArray();
    }

    private static boolean readFully(InputStream in, byte[] block) throws IOException {
        int read = 0;
        while (read < block.length) {
            int n = in.read(block, read, block.length - read);
            if (n < 0) {
                return false;
            }
            read += n;
        }
        return true;
    }

    private static boolean isZeroBlock(byte[] block) {
        for (byte b : block) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static String field(byte[] header, int offset, int length) {
        int end = offset;
        while (end < offset + length && header[end] != 0) {
            end++;
        }
        return new String(header, offset, end - offset, StandardCharsets.UTF_8);
    }

    private static long octal(byte[] header, int offset, int length) {
        String text = field(header, offset, length).trim();
        return text.isEmpty() ? 0 : Long.parseLong(text, 8);
    }

    private static String normalize(String name) {
        String n = name.replace('\\', '/');
        while (n.startsWith("./")) {
            n = n.substring(2);
        }
        return n;
    }
}
