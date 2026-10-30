package dev.bwdesigngroup.lint.designer.editor;

import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.ui.Icons;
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

    /** Places the findings to show in the editor's current text. */
    interface Source {
        List<Placement.Placed> place(String now);
    }

    private final Source source;
    private List<Placement.Placed> placed = List.of();

    LintParser(Source source) {
        this.source = source;
    }

    /** The findings as placed by the last parse. */
    List<Placement.Placed> placed() {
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
        List<Placement.Placed> out;
        try {
            out = source.place(now);
        } catch (RuntimeException e) {
            out = List.of();
        }
        for (Placement.Placed p : out) {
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
