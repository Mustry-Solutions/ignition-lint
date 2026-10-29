package dev.bwdesigngroup.lint.common;

import java.util.Arrays;

/**
 * Finds the JSON string literal around an offset of a JSON document and decodes it, keeping track
 * of where each decoded character came from. Scripts and expressions of a Perspective view are
 * stored as such strings; this maps a finding in {@code view.json} to the script an editor shows.
 */
public final class JsonStrings {
    private final String text;
    private final int[] starts;
    private final int[] ends;

    /** A decoded string and the range of a finding in it, in Java {@code char}s. */
    public record Decoded(String value, int offset, int length) {}

    public JsonStrings(String text) {
        this.text = text == null ? "" : text;
        int[] s = new int[64];
        int[] e = new int[64];
        int n = 0;
        int i = 0;
        int len = this.text.length();
        while (i < len) {
            char c = this.text.charAt(i);
            if (c == '"') {
                int start = i++;
                while (i < len) {
                    char d = this.text.charAt(i);
                    if (d == '\\') {
                        i += 2;
                        continue;
                    }
                    i++;
                    if (d == '"') {
                        break;
                    }
                }
                if (n == s.length) {
                    s = Arrays.copyOf(s, n * 2);
                    e = Arrays.copyOf(e, n * 2);
                }
                s[n] = start;
                e[n] = Math.min(i, len);
                n++;
            } else {
                i++;
            }
        }
        this.starts = Arrays.copyOf(s, n);
        this.ends = Arrays.copyOf(e, n);
    }

    /**
     * The string literal containing {@code [offset, offset + length)} decoded, with the range
     * mapped into the decoded value; null when the range is not inside one literal's content.
     */
    public Decoded decodeAt(int offset, int length) {
        int i = Arrays.binarySearch(starts, offset);
        int index = i >= 0 ? i : -i - 2;
        if (index < 0) {
            return null;
        }
        int contentStart = starts[index] + 1;
        int contentEnd = ends[index] - 1;
        int end = offset + Math.max(0, length);
        if (offset < contentStart || end > contentEnd) {
            return null;
        }
        StringBuilder value = new StringBuilder(contentEnd - contentStart);
        int decodedStart = -1;
        int decodedEnd = -1;
        int at = contentStart;
        while (at < contentEnd) {
            if (at == offset) {
                decodedStart = value.length();
            }
            if (at == end) {
                decodedEnd = value.length();
            }
            char c = text.charAt(at);
            if (c != '\\' || at + 1 >= contentEnd) {
                value.append(c);
                at++;
                continue;
            }
            char esc = text.charAt(at + 1);
            switch (esc) {
                case 'n' -> value.append('\n');
                case 't' -> value.append('\t');
                case 'r' -> value.append('\r');
                case 'b' -> value.append('\b');
                case 'f' -> value.append('\f');
                case 'u' -> {
                    if (at + 6 <= contentEnd) {
                        try {
                            value.append(
                                    (char) Integer.parseInt(text.substring(at + 2, at + 6), 16));
                            at += 6;
                            continue;
                        } catch (NumberFormatException e) {
                            value.append(esc);
                        }
                    } else {
                        value.append(esc);
                    }
                }
                default -> value.append(esc);
            }
            at += 2;
        }
        if (decodedStart < 0) {
            decodedStart = value.length();
        }
        if (decodedEnd < 0) {
            decodedEnd = value.length();
        }
        return new Decoded(value.toString(), decodedStart, Math.max(0, decodedEnd - decodedStart));
    }
}
