package dev.bwdesigngroup.lint.designer.editor;

import dev.bwdesigngroup.lint.common.TextIndex;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.ui.Icons;
import java.util.ArrayList;
import java.util.List;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.parser.AbstractParser;
import org.fife.ui.rsyntaxtextarea.parser.DefaultParseResult;
import org.fife.ui.rsyntaxtextarea.parser.DefaultParserNotice;
import org.fife.ui.rsyntaxtextarea.parser.ParseResult;
import org.fife.ui.rsyntaxtextarea.parser.ParserNotice;

/**
 * Shows the findings of one script file in its editor, the way the editor shows its own syntax
 * errors: a squiggle under the range and the message as its tooltip. Parsing only places the
 * findings the client already has; linting happens on the gateway.
 */
final class LintParser extends AbstractParser {

    /** A finding placed in the editor's current text. */
    record Placed(Finding finding, int start, int end) {}

    /** What the parser needs to know about its editor. */
    interface Source {
        /** The file's current findings. */
        List<Finding> findings();

        /** The text the findings were computed on (the file's text), or null when unknown. */
        String lintedText();

        /** Whether the editor shows the file as it is (true) or only the body of a function. */
        boolean wholeFile();
    }

    private final Source source;
    private List<Placed> placed = List.of();

    LintParser(Source source) {
        this.source = source;
    }

    /** The findings as placed by the last parse. */
    List<Placed> placed() {
        return placed;
    }

    @Override
    public ParseResult parse(RSyntaxDocument doc, String style) {
        DefaultParseResult result = new DefaultParseResult(this);
        Element root = doc.getDefaultRootElement();
        result.setParsedLines(0, Math.max(0, root.getElementCount() - 1));
        String now;
        try {
            now = doc.getText(0, doc.getLength());
        } catch (BadLocationException e) {
            return result;
        }
        String linted = source.lintedText();
        List<Placed> out = place(source.findings(), linted, now, source.wholeFile());
        for (Placed p : out) {
            int line = root.getElementIndex(p.start());
            DefaultParserNotice notice =
                    new DefaultParserNotice(
                            this,
                            p.finding().code() + ": " + p.finding().message(),
                            line,
                            p.start(),
                            Math.max(1, p.end() - p.start()));
            notice.setLevel(level(p.finding().severity()));
            notice.setColor(Icons.color(p.finding().severity()));
            notice.setToolTipText(tooltip(p.finding()));
            notice.setShowInEditor(true);
            result.addNotice(notice);
        }
        placed = out;
        return result;
    }

    /**
     * Places findings computed on {@code linted} in the editor's {@code now}: by offset with the
     * edits in between carried over when the editor shows the whole file, by aligned lines when it
     * shows a function body.
     */
    static List<Placed> place(List<Finding> findings, String linted, String now, boolean whole) {
        List<Placed> out = new ArrayList<>();
        if (findings.isEmpty()) {
            return out;
        }
        TextIndex nowIndex = new TextIndex(now);
        if (whole) {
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
                if (mapped < 0) {
                    continue;
                }
                out.add(clamped(f, mapped, mapped + (end - start), now, nowIndex));
            }
            return out;
        }
        if (linted == null) {
            return out;
        }
        LineMapping mapping = LineMapping.align(linted, now);
        if (mapping == null) {
            return out;
        }
        for (Finding f : findings) {
            int line = mapping.editorLine(f.line());
            if (line < 1) {
                continue;
            }
            int start = nowIndex.offset(line, mapping.editorColumn(f.column()));
            int endLine = mapping.editorLine(f.endLine());
            int end =
                    endLine < 1
                            ? start
                            : nowIndex.offset(endLine, mapping.editorColumn(f.endColumn()));
            out.add(clamped(f, start, Math.max(start, end), now, nowIndex));
        }
        return out;
    }

    /** At least one character, not past the end of the start line unless the range is longer. */
    private static Placed clamped(Finding f, int start, int end, String now, TextIndex index) {
        start = Math.max(0, Math.min(start, now.length()));
        end = Math.max(start, Math.min(end, now.length()));
        if (end == start) {
            int lineEnd = index.lineEnd(index.lineOf(start));
            if (lineEnd > 0 && lineEnd <= now.length() && now.charAt(lineEnd - 1) == '\n') {
                lineEnd--;
            }
            if (start < lineEnd) {
                end = start + 1;
            } else if (start > 0 && now.charAt(start - 1) != '\n') {
                start--;
            }
        }
        return new Placed(f, start, Math.max(end, start));
    }

    private static ParserNotice.Level level(Severity severity) {
        return switch (severity) {
            case ERROR -> ParserNotice.Level.ERROR;
            case WARNING -> ParserNotice.Level.WARNING;
            default -> ParserNotice.Level.INFO;
        };
    }

    static String tooltip(Finding f) {
        StringBuilder b = new StringBuilder("<html><b>");
        b.append(escape(f.code())).append("</b> ").append(escape(f.message()));
        if (f.isFixable()) {
            b.append("<br>").append(escape(I18n.get("tip.fix", f.fix().message())));
        }
        return b.append("</html>").toString();
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
