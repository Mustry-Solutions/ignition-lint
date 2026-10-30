package dev.bwdesigngroup.lint.designer.ui;

import java.awt.Dimension;
import java.awt.Window;
import java.awt.event.KeyEvent;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

/** A rule's documentation in a small window, from the Markdown the linter ships. */
public final class RuleDocs {
    private RuleDocs() {}

    public static void show(java.awt.Component owner, String title, String markdown) {
        Window window = owner == null ? null : SwingUtilities.getWindowAncestor(owner);
        JDialog dialog = new JDialog(window, title);
        JEditorPane pane = new JEditorPane("text/html", toHtml(markdown));
        pane.setEditable(false);
        pane.setCaretPosition(0);
        pane.setName("IgnitionLint.RuleDocs");
        dialog.getContentPane().add(new JScrollPane(pane));
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.getRootPane()
                .registerKeyboardAction(
                        e -> dialog.dispose(),
                        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                        JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setSize(new Dimension(640, 520));
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    /** Headings, paragraphs, lists, fenced code and inline code: what rule pages use. */
    static String toHtml(String markdown) {
        StringBuilder html = new StringBuilder("<html><body style='font-family:sans-serif'>");
        boolean code = false;
        boolean list = false;
        StringBuilder paragraph = new StringBuilder();
        for (String line : (markdown == null ? "" : markdown).split("\n", -1)) {
            if (line.startsWith("```")) {
                flush(html, paragraph);
                if (list) {
                    html.append("</ul>");
                    list = false;
                }
                html.append(code ? "</pre>" : "<pre>");
                code = !code;
                continue;
            }
            if (code) {
                html.append(escape(line)).append('\n');
                continue;
            }
            if (line.isBlank()) {
                flush(html, paragraph);
                if (list) {
                    html.append("</ul>");
                    list = false;
                }
                continue;
            }
            int level = 0;
            while (level < line.length() && line.charAt(level) == '#') {
                level++;
            }
            if (level > 0 && level < line.length() && line.charAt(level) == ' ') {
                flush(html, paragraph);
                int h = Math.min(level + 1, 4);
                html.append("<h")
                        .append(h)
                        .append('>')
                        .append(inline(line.substring(level + 1)))
                        .append("</h")
                        .append(h)
                        .append('>');
                continue;
            }
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("* ") || trimmed.startsWith("- ")) {
                flush(html, paragraph);
                if (!list) {
                    html.append("<ul>");
                    list = true;
                }
                html.append("<li>").append(inline(trimmed.substring(2))).append("</li>");
                continue;
            }
            if (paragraph.length() > 0) {
                paragraph.append(' ');
            }
            paragraph.append(line.strip());
        }
        flush(html, paragraph);
        if (list) {
            html.append("</ul>");
        }
        if (code) {
            html.append("</pre>");
        }
        return html.append("</body></html>").toString();
    }

    private static void flush(StringBuilder html, StringBuilder paragraph) {
        if (paragraph.length() > 0) {
            html.append("<p>").append(inline(paragraph.toString())).append("</p>");
            paragraph.setLength(0);
        }
    }

    private static String inline(String text) {
        StringBuilder out = new StringBuilder();
        boolean code = false;
        for (String part : escape(text).split("`", -1)) {
            out.append(code ? "<code>" + part + "</code>" : part);
            code = !code;
        }
        return out.toString();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
