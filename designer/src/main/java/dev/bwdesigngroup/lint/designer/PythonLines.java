package dev.bwdesigngroup.lint.designer;

import java.util.ArrayList;
import java.util.List;

/**
 * What a suppression comment needs to know about each line of a Python script: where its comment
 * starts, and whether the line ends inside a string or with a backslash continuation (no comment
 * can go at the end of either). String literals of every kind are skipped, so a {@code #} in a
 * string is never a comment, as in the linter's own lexer.
 */
final class PythonLines {

    /**
     * One line.
     *
     * @param comment offset of the line's comment in the text, or -1
     * @param openEnd whether the line ends inside a string or with a backslash continuation
     */
    record Line(int start, int end, int comment, boolean openEnd) {}

    private PythonLines() {}

    /** The lines of a script, split at {@code \n} like the linter's positions. */
    static List<Line> of(String text) {
        List<Line> lines = new ArrayList<>();
        int lineStart = 0;
        int comment = -1;
        char quote = 0;
        boolean triple = false;
        int i = 0;
        int n = text.length();
        while (i <= n) {
            if (i == n || text.charAt(i) == '\n') {
                boolean inString = quote != 0;
                boolean continued = !inString && endsWithBackslash(text, lineStart, i);
                if (inString && !triple && !endsWithBackslash(text, lineStart, i)) {
                    // an unterminated single-quoted string ends with its line
                    quote = 0;
                    inString = false;
                }
                lines.add(new Line(lineStart, i, comment, inString || continued));
                lineStart = i + 1;
                comment = -1;
                i++;
                continue;
            }
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    // skips the escaped character, but never past the end of the line
                    i += i + 1 < n && text.charAt(i + 1) != '\n' ? 2 : 1;
                    continue;
                }
                if (c == quote) {
                    if (!triple) {
                        quote = 0;
                    } else if (text.startsWith(tripleOf(quote), i)) {
                        quote = 0;
                        i += 3;
                        continue;
                    }
                }
                i++;
                continue;
            }
            if (c == '#') {
                comment = i;
                i = indexOfNewline(text, i);
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                triple = text.startsWith(tripleOf(c), i);
                i += triple ? 3 : 1;
                continue;
            }
            i++;
        }
        return lines;
    }

    private static String tripleOf(char quote) {
        return String.valueOf(quote).repeat(3);
    }

    private static int indexOfNewline(String text, int from) {
        int at = text.indexOf('\n', from);
        return at < 0 ? text.length() : at;
    }

    /** Whether the line's content (before any {@code \r}) ends with an unescaped backslash. */
    private static boolean endsWithBackslash(String text, int start, int end) {
        int last = end - 1;
        if (last >= start && text.charAt(last) == '\r') {
            last--;
        }
        int count = 0;
        while (last >= start && text.charAt(last) == '\\') {
            count++;
            last--;
        }
        return count % 2 == 1;
    }
}
