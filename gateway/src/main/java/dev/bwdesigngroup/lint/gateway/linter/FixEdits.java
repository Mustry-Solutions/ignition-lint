package dev.bwdesigngroup.lint.gateway.linter;

import dev.bwdesigngroup.lint.common.TextIndex;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Applies the edits of one fix to the text of the file it was computed for. */
public final class FixEdits {
    private FixEdits() {}

    /**
     * @return the new text
     * @throws IllegalArgumentException when an edit is in another file, has no position, or edits
     *     overlap
     */
    public static String apply(String text, String file, Diagnostic.Fix fix) {
        if (fix == null || fix.edits() == null || fix.edits().isEmpty()) {
            throw new IllegalArgumentException("the finding has no fix");
        }
        TextIndex index = new TextIndex(text);
        record Span(int start, int end, String content) {}
        List<Span> spans = new ArrayList<>();
        for (Diagnostic.Edit edit : fix.edits()) {
            if (edit.filename() != null
                    && file != null
                    && !Findings.normalize(edit.filename()).equals(file)) {
                throw new IllegalArgumentException(
                        "the fix also edits " + Findings.normalize(edit.filename()));
            }
            if (edit.location() == null || edit.endLocation() == null) {
                throw new IllegalArgumentException("the fix has an edit without a position");
            }
            int start = index.offset(edit.location().row(), edit.location().column());
            int end = index.offset(edit.endLocation().row(), edit.endLocation().column());
            if (end < start) {
                throw new IllegalArgumentException("the fix has an inverted edit");
            }
            spans.add(new Span(start, end, edit.content() == null ? "" : edit.content()));
        }
        spans.sort(Comparator.comparingInt(Span::start).thenComparingInt(Span::end));
        for (int i = 1; i < spans.size(); i++) {
            if (spans.get(i).start() < spans.get(i - 1).end()) {
                throw new IllegalArgumentException("the fix has overlapping edits");
            }
        }
        StringBuilder out = new StringBuilder(text);
        for (int i = spans.size() - 1; i >= 0; i--) {
            Span s = spans.get(i);
            out.replace(s.start(), s.end(), s.content());
        }
        return out.toString();
    }
}
