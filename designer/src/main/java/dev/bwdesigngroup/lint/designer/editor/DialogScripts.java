package dev.bwdesigngroup.lint.designer.editor;

import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import dev.bwdesigngroup.lint.common.TextIndex;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.designer.Fixer;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.LintClient;
import dev.bwdesigngroup.lint.designer.ProjectFiles;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.Timer;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;

/**
 * Shows findings in the script and expression editors of the Designer's dialogs: Perspective's
 * event actions, binding expressions and transforms, message handlers, custom methods and change
 * scripts. These editors do not say what they edit, so a finding is shown where the text it was
 * computed on lines up with the editor's text (the view's stored script against the script with its
 * {@code def} line, for one). Only findings of the view being edited are considered.
 */
public final class DialogScripts {
    private static final int SCAN_MS = 700;

    private final DesignerContext context;
    private final LintClient client;
    private final ScriptEditors editors;
    private final Supplier<ResourcePath> editedResource;
    private final Map<RSyntaxTextArea, Attached> attached = new WeakHashMap<>();
    private final Runnable onFindings = this::reparseAll;
    private final Timer timer = new Timer(SCAN_MS, e -> scan());

    /**
     * @param editedResource the resource of the selected editor (the view a dialog belongs to)
     */
    public DialogScripts(
            DesignerContext context,
            LintClient client,
            ScriptEditors editors,
            Supplier<ResourcePath> editedResource) {
        this.context = context;
        this.client = client;
        this.editors = editors;
        this.editedResource = editedResource;
    }

    public void start() {
        client.addListener(onFindings);
        timer.start();
    }

    public void stop() {
        timer.stop();
        client.removeListener(onFindings);
        for (Attached a : new ArrayList<>(attached.values())) {
            a.detach();
        }
        attached.clear();
    }

    private void scan() {
        attached.values().removeIf(a -> !a.area.isDisplayable() && a.detach());
        for (Window window : Window.getWindows()) {
            if (window == context.getFrame() || !window.isShowing()) {
                continue;
            }
            collect(window);
        }
    }

    private void collect(Component c) {
        if (c instanceof RSyntaxTextArea area) {
            if (!attached.containsKey(area) && !editors.manages(area)) {
                attached.put(area, new Attached(area));
            }
            return;
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                collect(child);
            }
        }
    }

    private void reparseAll() {
        for (Attached a : attached.values()) {
            a.area.forceReparsing(a.parser);
        }
    }

    /** One dialog editor with findings shown in it. */
    private final class Attached implements LintParser.Source, PopupMenuListener {
        final RSyntaxTextArea area;
        final LintParser parser;
        final List<Component> items = new ArrayList<>();

        Attached(RSyntaxTextArea area) {
            this.area = area;
            this.parser = new LintParser(this);
            area.addParser(parser);
            JPopupMenu menu = area.getPopupMenu();
            if (menu != null) {
                menu.addPopupMenuListener(this);
            }
            area.forceReparsing(parser);
        }

        /** Always true, for use in a removeIf. */
        boolean detach() {
            area.removeParser(parser);
            JPopupMenu menu = area.getPopupMenu();
            if (menu != null) {
                menu.removePopupMenuListener(this);
                removeItems(menu);
            }
            return true;
        }

        @Override
        public List<Placement.Placed> place(String now) {
            ResourcePath view = editedResource.get();
            if (view == null || now.isBlank()) {
                return List.of();
            }
            List<Placement.Anchor> anchors = new ArrayList<>();
            for (Finding f : client.findings()) {
                if (f.embedded() != null && view.equals(ProjectFiles.resourcePath(f))) {
                    Finding.Embedded e = f.embedded();
                    anchors.add(
                            new Placement.Anchor(
                                    f, e.text(), e.offset(), e.offset() + Math.max(0, e.length())));
                }
            }
            return anchors.isEmpty() ? List.of() : Placement.byLines(anchors, now);
        }

        @Override
        public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
            JPopupMenu menu = (JPopupMenu) e.getSource();
            removeItems(menu);
            if (!SyntaxConstants.SYNTAX_STYLE_PYTHON.equals(area.getSyntaxEditingStyle())) {
                return;
            }
            int at = clickedOffset();
            int index = 0;
            for (Placement.Placed p : parser.placed()) {
                if (at < p.start() || at > p.end()) {
                    continue;
                }
                Finding f = p.finding();
                int line = new TextIndex(area.getText()).lineOf(p.start());
                JMenuItem item = new JMenuItem(I18n.get("action.suppress", f.code()));
                item.addActionListener(ev -> suppress(line, f.code()));
                menu.insert(item, index++);
                items.add(item);
            }
            if (index > 0) {
                JPopupMenu.Separator separator = new JPopupMenu.Separator();
                menu.insert(separator, index);
                items.add(separator);
            }
        }

        /** Edits the dialog's own text; the user keeps it with the dialog's OK or Apply. */
        private void suppress(int line, String code) {
            String text = area.getText();
            String updated = Fixer.withSuppression(text, line, code);
            if (updated != null && !updated.equals(text)) {
                int caret = area.getCaretPosition();
                area.beginAtomicEdit();
                try {
                    area.setText(updated);
                } finally {
                    area.endAtomicEdit();
                }
                area.setCaretPosition(Math.min(caret, area.getDocument().getLength()));
            }
        }

        private int clickedOffset() {
            Point p = area.getMousePosition();
            if (p != null) {
                int offset = area.viewToModel2D(p);
                if (offset >= 0) {
                    return offset;
                }
            }
            return area.getCaretPosition();
        }

        void removeItems(JPopupMenu menu) {
            for (Component c : items) {
                menu.remove(c);
            }
            items.clear();
        }

        @Override
        public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {}

        @Override
        public void popupMenuCanceled(PopupMenuEvent e) {}
    }
}
