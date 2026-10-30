package dev.bwdesigngroup.lint.designer.editor;

import java.util.HashMap;
import java.util.Map;

/**
 * Where the lines of a text the linter saw appear in a text an editor shows, when the two hold the
 * same code in different wrappings: a gateway event script is stored with its {@code def} line and
 * shown without it, a Perspective script is stored without its {@code def} line and shown with it,
 * and either may be indented differently. Lines match when they are equal after their leading
 * whitespace; up to {@value #MAX_HEADER} extra lines at the top of either text are skipped. Lines
 * the user changed since the lint simply do not match.
 */
final class LineAlignment {
    static final int MAX_HEADER = 4;
    /** At least this share of the source's non-blank lines must match. */
    private static final double MIN_MATCH = 0.6;

    private final String[] source;
    private final String[] editor;
    private final int[] sourceStarts;
    private final int[] editorStarts;
    /** Source line index to editor line index, for matched lines. */
    private final Map<Integer, Integer> lines;

    private LineAlignment(String source, String editor, Map<Integer, Integer> lines) {
        this.source = source.split("\n", -1);
        this.editor = editor.split("\n", -1);
        this.sourceStarts = starts(this.source);
        this.editorStarts = starts(this.editor);
        this.lines = lines;
    }

    /** The alignment of {@code source} in {@code editor}, or null when they do not match. */
    static LineAlignment of(String source, String editor) {
        String[] s = source.split("\n", -1);
        String[] e = editor.split("\n", -1);
        int nonBlank = 0;
        for (String line : s) {
            if (!stripped(line).isEmpty()) {
                nonBlank++;
            }
        }
        if (nonBlank == 0) {
            return null;
        }
        Map<Integer, Integer> best = null;
        for (int skipSource = 0; skipSource <= MAX_HEADER; skipSource++) {
            for (int skipEditor = 0; skipEditor <= MAX_HEADER; skipEditor++) {
                if (skipSource > 0 && skipEditor > 0) {
                    continue;
                }
                Map<Integer, Integer> matched = new HashMap<>();
                for (int i = 0; skipSource + i < s.length && skipEditor + i < e.length; i++) {
                    String a = stripped(s[skipSource + i]);
                    String b = stripped(e[skipEditor + i]);
                    if (!a.isEmpty() && a.equals(b)) {
                        matched.put(skipSource + i, skipEditor + i);
                    }
                }
                if (best == null || matched.size() > best.size()) {
                    best = matched;
                }
            }
        }
        if (best == null || best.size() < Math.ceil(nonBlank * MIN_MATCH)) {
            return null;
        }
        return new LineAlignment(source, editor, best);
    }

    /** The editor offset of a source offset, or -1 when its line did not match. */
    int map(int sourceOffset) {
        int line = lineOf(sourceStarts, sourceOffset);
        Integer target = lines.get(line);
        if (target == null) {
            return -1;
        }
        int column = sourceOffset - sourceStarts[line];
        int fromIndent = indent(source[line]);
        int toIndent = indent(editor[target]);
        int mapped = Math.max(toIndent, column - fromIndent + toIndent);
        return editorStarts[target] + Math.min(mapped, strippedLength(editor[target]));
    }

    private static int lineOf(int[] starts, int offset) {
        int line = 0;
        while (line + 1 < starts.length && starts[line + 1] <= offset) {
            line++;
        }
        return line;
    }

    private static int[] starts(String[] lines) {
        int[] out = new int[lines.length];
        int at = 0;
        for (int i = 0; i < lines.length; i++) {
            out[i] = at;
            at += lines[i].length() + 1;
        }
        return out;
    }

    private static int indent(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    /** The line without a trailing {@code \r}. */
    private static int strippedLength(String line) {
        return line.endsWith("\r") ? line.length() - 1 : line.length();
    }

    private static String stripped(String line) {
        return line.substring(indent(line), strippedLength(line)).stripTrailing();
    }
}
