package dev.bwdesigngroup.lint.common;

import java.util.Arrays;

/**
 * Converts the linter's positions to offsets in a Java string. The linter numbers lines as Jython
 * does ({@code \n} ends a line, also inside {@code \r\n}; a lone {@code \r} does not) and counts
 * columns in characters (Unicode code points), both from 1. Java strings count UTF-16 units, so
 * text with characters outside the Basic Multilingual Plane needs the conversion.
 */
public final class TextIndex {
    private final String text;
    private final int[] lineStarts;

    public TextIndex(String text) {
        this.text = text == null ? "" : text;
        int[] starts = new int[16];
        int count = 0;
        starts[count++] = 0;
        for (int i = 0; i < this.text.length(); i++) {
            if (this.text.charAt(i) == '\n') {
                if (count == starts.length) {
                    starts = Arrays.copyOf(starts, count * 2);
                }
                starts[count++] = i + 1;
            }
        }
        this.lineStarts = Arrays.copyOf(starts, count);
    }

    public int lineCount() {
        return lineStarts.length;
    }

    /**
     * The offset of a 1-based line and character column, clamped to the text: a line past the end
     * gives the text's length, a column past the line's end gives the end of the line (before its
     * {@code \n}).
     */
    public int offset(int line, int column) {
        if (line < 1) {
            return 0;
        }
        if (line > lineStarts.length) {
            return text.length();
        }
        int start = lineStarts[line - 1];
        int end = line < lineStarts.length ? lineStarts[line] - 1 : text.length();
        int at = start;
        for (int c = 1; c < column && at < end; c++) {
            at += Character.charCount(text.codePointAt(at));
        }
        return Math.min(at, end);
    }

    /** The 1-based line holding a Java offset. */
    public int lineOf(int offset) {
        int i = Arrays.binarySearch(lineStarts, Math.max(0, offset));
        return i >= 0 ? i + 1 : -i - 1;
    }

    /** The 1-based character column of a Java offset on its line. */
    public int columnOf(int offset) {
        int clamped = Math.max(0, Math.min(offset, text.length()));
        int start = lineStarts[lineOf(clamped) - 1];
        return text.codePointCount(start, clamped) + 1;
    }

    /** The offset just past the end of a 1-based line, its {@code \n} included. */
    public int lineEnd(int line) {
        if (line < 1) {
            return 0;
        }
        return line < lineStarts.length ? lineStarts[line] : text.length();
    }

    public String text() {
        return text;
    }
}
