package dev.bwdesigngroup.lint.designer.editor;

import dev.bwdesigngroup.lint.common.TextIndex;
import dev.bwdesigngroup.lint.common.model.Finding;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Places findings computed on one text in the text an editor shows now. */
public final class Placement {

    /** A finding placed in the editor's current text. */
    record Placed(Finding finding, int start, int end) {}

    /** A finding's range in the text it was computed on. */
    record Anchor(Finding finding, String source, int start, int end) {}

    private Placement() {}

    /**
     * For an editor that shows the linted file itself: by offset, with the edits made since carried
     * over (ranges in the edited region are dropped until the next lint).
     */
    static List<Placed> byShift(List<Finding> findings, String linted, String now) {
        List<Placed> out = new ArrayList<>();
        String base = linted == null ? now : linted;
        TextShift shift = TextShift.between(base, now);
        TextIndex baseIndex = new TextIndex(base);
        for (Finding f : findings) {
            int start = f.offset() >= 0 ? f.offset() : baseIndex.offset(f.line(), f.column());
            int end =
                    f.offset() >= 0
                            ? start + Math.max(0, f.length())
                            : baseIndex.offset(f.endLine(), f.endColumn());
            if (start > base.length() || end > base.length()) {
                continue;
            }
            int mapped = shift.map(start, end);
            if (mapped >= 0) {
                out.add(clamped(f, mapped, mapped + (end - start), now));
            }
        }
        return out;
    }

    /**
     * Where a finding computed on {@code linted} starts in {@code now}, or -1 when the edits since
     * removed it.
     */
    public static int locate(Finding f, String linted, String now) {
        List<Placed> placed = byShift(List.of(f), linted, now);
        return placed.isEmpty() ? -1 : placed.get(0).start();
    }

    /** For an editor that shows the linted code in another wrapping: by aligned lines. */
    static List<Placed> byLines(List<Anchor> anchors, String now) {
        List<Placed> out = new ArrayList<>();
        Map<String, LineAlignment> alignments = new HashMap<>();
        for (Anchor a : anchors) {
            LineAlignment alignment =
                    alignments.computeIfAbsent(a.source(), s -> LineAlignment.of(s, now));
            if (alignment == null) {
                continue;
            }
            int start = alignment.map(a.start());
            if (start < 0) {
                continue;
            }
            int end = alignment.map(Math.max(a.start(), a.end()));
            out.add(clamped(a.finding(), start, end < 0 ? start : Math.max(start, end), now));
        }
        return out;
    }

    /** At least one character, inside the text. */
    static Placed clamped(Finding f, int start, int end, String now) {
        start = Math.max(0, Math.min(start, now.length()));
        end = Math.max(start, Math.min(end, now.length()));
        if (end == start) {
            if (start < now.length() && now.charAt(start) != '\n') {
                end = start + 1;
            } else if (start > 0 && now.charAt(start - 1) != '\n') {
                start--;
            }
        }
        return new Placed(f, start, Math.max(end, start));
    }
}
