package dev.bwdesigngroup.lint.designer.editor;

/**
 * Carries ranges of the text that was linted over to the text an editor shows now, when the user
 * typed since: ranges before the edited region stay, ranges after it move by the change in length,
 * ranges that touch it are dropped until the next lint.
 */
final class TextShift {
    private final int prefix;
    private final int oldEditEnd;
    private final int delta;

    private TextShift(int prefix, int oldEditEnd, int delta) {
        this.prefix = prefix;
        this.oldEditEnd = oldEditEnd;
        this.delta = delta;
    }

    static TextShift between(String linted, String now) {
        int max = Math.min(linted.length(), now.length());
        int p = 0;
        while (p < max && linted.charAt(p) == now.charAt(p)) {
            p++;
        }
        int s = 0;
        while (s < max - p
                && linted.charAt(linted.length() - 1 - s) == now.charAt(now.length() - 1 - s)) {
            s++;
        }
        return new TextShift(p, linted.length() - s, now.length() - linted.length());
    }

    /** The start of {@code [start, end)} in the current text, or -1 when it was edited. */
    int map(int start, int end) {
        if (end <= prefix && start <= prefix) {
            return start;
        }
        if (start >= oldEditEnd) {
            return start + delta;
        }
        return -1;
    }
}
