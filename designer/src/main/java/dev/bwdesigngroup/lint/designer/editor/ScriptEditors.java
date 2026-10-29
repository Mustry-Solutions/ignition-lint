package dev.bwdesigngroup.lint.designer.editor;

import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.IgnitionDesigner;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.scripteditor.workspace.ScriptTab;
import com.inductiveautomation.ignition.designer.scripteditor.workspace.ScriptWorkspace;
import com.inductiveautomation.ignition.designer.tabbedworkspace.ResourceEditor;
import com.inductiveautomation.ignition.designer.tabbedworkspace.TabbedWorkspaceListener;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.common.ResourceFile;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.LintClient;
import dev.bwdesigngroup.lint.designer.ProjectFiles;
import dev.bwdesigngroup.lint.designer.ui.Icons;
import dev.bwdesigngroup.lint.designer.ui.ProblemActions;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.text.BadLocationException;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Puts findings into the script editors of the Scripting workspace (project library and gateway
 * events): squiggles with the message as tooltip, and Fix and Suppress in the right-click menu.
 *
 * <p>A project library editor shows its file as it is, so its unsaved text is linted live while the
 * user types. A gateway event editor shows only the body of its function; it is committed when the
 * user pauses, so the linter sees the file the Designer would save.
 */
public final class ScriptEditors {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Editors");
    private static final int TYPING_PAUSE_MS = 500;

    private final DesignerContext context;
    private final LintClient client;
    private final ProjectFiles files;
    private final Runnable onTyped;
    private final Map<ResourceEditor<?>, Attached> attached = new IdentityHashMap<>();
    private ProblemActions actions;
    private ScriptWorkspace workspace;
    private final TabbedWorkspaceListener listener =
            new TabbedWorkspaceListener() {
                @Override
                public void editorOpened(ResourceEditor editor) {
                    attachLater(editor, 0);
                }

                @Override
                public void editorClosed(ResourceEditor editor) {
                    detach(editor);
                }
            };
    private final Runnable onFindings = this::reparseAll;

    /**
     * @param onTyped called after the user pauses typing in a project library editor
     */
    public ScriptEditors(
            DesignerContext context, LintClient client, ProjectFiles files, Runnable onTyped) {
        this.context = context;
        this.client = client;
        this.files = files;
        this.onTyped = onTyped;
    }

    public void setActions(ProblemActions actions) {
        this.actions = actions;
    }

    public void start() {
        if (!(context.getFrame() instanceof IgnitionDesigner designer)) {
            return;
        }
        workspace = designer.getScriptWorkspace();
        if (workspace == null) {
            return;
        }
        workspace.addTabbedWorkspaceListener(listener);
        for (ResourceEditor<?> editor : workspace.getEditors()) {
            attachLater(editor, 0);
        }
        client.addListener(onFindings);
    }

    public void stop() {
        client.removeListener(onFindings);
        if (workspace != null) {
            workspace.removeTabbedWorkspaceListener(listener);
        }
        for (ResourceEditor<?> editor : new ArrayList<>(attached.keySet())) {
            detach(editor);
        }
    }

    /** The scripting workspace, or null when the Designer has none. */
    public ScriptWorkspace workspace() {
        return workspace;
    }

    /**
     * The text of every open project library editor that differs from what the project holds, by
     * project file.
     */
    public Map<String, String> liveTexts() {
        Map<String, String> out = new HashMap<>();
        for (Attached a : attached.values()) {
            if (!a.whole) {
                continue;
            }
            String text = a.area.getText();
            if (!files.committedText(a.file).map(text::equals).orElse(false)) {
                out.put(a.file.projectPath(), text);
            }
        }
        return out;
    }

    /** The current text of a file shown whole in an open editor. */
    public Optional<String> liveText(ResourceFile file) {
        Attached a = find(file);
        return a != null && a.whole ? Optional.of(a.area.getText()) : Optional.empty();
    }

    /** Commits the editor of a file, if one is open, so the project holds what it shows. */
    public void commit(ResourceFile file) {
        Attached a = find(file);
        if (a != null) {
            a.editor.commit();
        }
    }

    /**
     * Replaces the text of a file shown whole in an open editor with one undoable edit of the
     * changed part. Returns false when no such editor is open.
     */
    public boolean replaceText(ResourceFile file, String text) {
        Attached a = find(file);
        if (a == null || !a.whole) {
            return false;
        }
        String now = a.area.getText();
        if (now.equals(text)) {
            return true;
        }
        int max = Math.min(now.length(), text.length());
        int p = 0;
        while (p < max && now.charAt(p) == text.charAt(p)) {
            p++;
        }
        int s = 0;
        while (s < max - p
                && now.charAt(now.length() - 1 - s) == text.charAt(text.length() - 1 - s)) {
            s++;
        }
        a.area.beginAtomicEdit();
        try {
            a.area.getDocument().remove(p, now.length() - s - p);
            a.area.getDocument().insertString(p, text.substring(p, text.length() - s), null);
        } catch (BadLocationException e) {
            logger.warn("Could not apply a fix to {}", file.projectPath(), e);
            return false;
        } finally {
            a.area.endAtomicEdit();
        }
        return true;
    }

    /** Selects a finding's range in the open editor of its file and focuses it. */
    public boolean select(ResourceFile file, Finding finding) {
        Attached a = find(file);
        if (a == null) {
            return false;
        }
        a.area.forceReparsing(a.parser);
        for (Placement.Placed p : a.parser.placed()) {
            if (p.finding().equals(finding)) {
                a.area.setCaretPosition(Math.min(p.end(), a.area.getDocument().getLength()));
                a.area.moveCaretPosition(p.start());
                a.area.requestFocusInWindow();
                return true;
            }
        }
        // Not placed (e.g. a header line): go to the line.
        try {
            int line = Math.max(0, Math.min(finding.line() - 1, a.area.getLineCount() - 1));
            a.area.setCaretPosition(a.area.getLineStartOffset(line));
            a.area.requestFocusInWindow();
            return true;
        } catch (BadLocationException e) {
            return false;
        }
    }

    /** Whether a text area belongs to an editor of the Scripting workspace. */
    public boolean manages(RSyntaxTextArea area) {
        for (Attached a : attached.values()) {
            if (a.area == area) {
                return true;
            }
        }
        return false;
    }

    /** Whether a file is open in an editor here. */
    public boolean isOpen(ResourceFile file) {
        return find(file) != null;
    }

    private Attached find(ResourceFile file) {
        for (Attached a : attached.values()) {
            if (a.file.equals(file)) {
                return a;
            }
        }
        return null;
    }

    private void reparseAll() {
        for (Attached a : attached.values()) {
            a.area.forceReparsing(a.parser);
        }
    }

    /** Editors build their text area lazily; try a few times after they open. */
    private void attachLater(ResourceEditor<?> editor, int attempt) {
        SwingUtilities.invokeLater(
                () -> {
                    if (attached.containsKey(editor) || attempt > 8) {
                        return;
                    }
                    if (!attach(editor)) {
                        Timer retry = new Timer(250, e -> attachLater(editor, attempt + 1));
                        retry.setRepeats(false);
                        retry.start();
                    }
                });
    }

    private boolean attach(ResourceEditor<?> editor) {
        ResourcePath path = editor.getResourcePath();
        ResourceFile file = scriptFile(path);
        if (file == null) {
            return true;
        }
        RSyntaxTextArea area = findTextArea(editor);
        if (area == null) {
            return false;
        }
        boolean whole = editor instanceof ScriptTab;
        Attached a = new Attached(editor, file, area, whole);
        attached.put(editor, a);
        area.addParser(a.parser);
        area.getDocument().addDocumentListener(a);
        JPopupMenu menu = area.getPopupMenu();
        if (menu != null) {
            menu.addPopupMenuListener(a);
        }
        area.forceReparsing(a.parser);
        logger.debug("Showing findings in the editor of {}", file.projectPath());
        return true;
    }

    private void detach(ResourceEditor<?> editor) {
        Attached a = attached.remove(editor);
        if (a == null) {
            return;
        }
        a.typing.stop();
        a.area.removeParser(a.parser);
        a.area.getDocument().removeDocumentListener(a);
        JPopupMenu menu = a.area.getPopupMenu();
        if (menu != null) {
            menu.removePopupMenuListener(a);
            a.removeItems(menu);
        }
    }

    /** The {@code .py} data file of a script resource, or null when it has none. */
    private ResourceFile scriptFile(ResourcePath path) {
        for (ResourceFile file : files.files(path)) {
            if (file.dataKey().endsWith(".py")) {
                return file;
            }
        }
        return null;
    }

    private static RSyntaxTextArea findTextArea(Component c) {
        if (c instanceof RSyntaxTextArea area) {
            return area;
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                RSyntaxTextArea found = findTextArea(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** One editor with findings shown in it. */
    private final class Attached implements DocumentListener, PopupMenuListener, LintParser.Source {
        final ResourceEditor<?> editor;
        final ResourceFile file;
        final RSyntaxTextArea area;
        final boolean whole;
        final LintParser parser;
        final Timer typing;
        final List<Component> items = new ArrayList<>();

        Attached(ResourceEditor<?> editor, ResourceFile file, RSyntaxTextArea area, boolean whole) {
            this.editor = editor;
            this.file = file;
            this.area = area;
            this.whole = whole;
            this.parser = new LintParser(this);
            this.typing = new Timer(TYPING_PAUSE_MS, e -> paused());
            this.typing.setRepeats(false);
        }

        private void paused() {
            if (whole) {
                onTyped.run();
            } else {
                // The body editor's file form exists only once committed.
                editor.commit();
            }
        }

        @Override
        public List<Placement.Placed> place(String now) {
            List<Finding> findings = client.findingsFor(file.projectPath());
            if (findings.isEmpty()) {
                return List.of();
            }
            String linted = client.lintedText(file.projectPath());
            if (linted == null) {
                linted = files.committedText(file).orElse(null);
            }
            if (whole) {
                return Placement.byShift(findings, linted, now);
            }
            if (linted == null) {
                return List.of();
            }
            List<Placement.Anchor> anchors = new ArrayList<>();
            for (Finding f : findings) {
                if (f.offset() >= 0) {
                    anchors.add(
                            new Placement.Anchor(
                                    f, linted, f.offset(), f.offset() + Math.max(0, f.length())));
                }
            }
            return Placement.byLines(anchors, now);
        }

        @Override
        public void insertUpdate(DocumentEvent e) {
            typing.restart();
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            typing.restart();
        }

        @Override
        public void changedUpdate(DocumentEvent e) {}

        @Override
        public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
            JPopupMenu menu = (JPopupMenu) e.getSource();
            removeItems(menu);
            if (actions == null) {
                return;
            }
            int at = clickedOffset();
            List<Finding> here = new ArrayList<>();
            for (Placement.Placed p : parser.placed()) {
                if (at >= p.start() && at <= p.end()) {
                    here.add(p.finding());
                }
            }
            int index = 0;
            for (Finding f : here) {
                if (f.isFixable()) {
                    String label =
                            f.fix().isSafe()
                                    ? I18n.get("action.fix", f.fix().message())
                                    : I18n.get("action.fixUnsafe", f.fix().message());
                    index = addItem(menu, index, label, () -> actions.fix(f), true);
                }
            }
            for (Finding f : here) {
                if (actions.canSuppress(f)) {
                    index =
                            addItem(
                                    menu,
                                    index,
                                    I18n.get("action.suppress", f.code()),
                                    () -> actions.suppress(f),
                                    false);
                }
            }
            if (index > 0) {
                JPopupMenu.Separator separator = new JPopupMenu.Separator();
                menu.insert(separator, index);
                items.add(separator);
            }
        }

        private int addItem(JPopupMenu menu, int index, String label, Runnable body, boolean fix) {
            JMenuItem item = new JMenuItem(label, fix ? Icons.fix() : null);
            item.addActionListener(ev -> body.run());
            menu.insert(item, index);
            items.add(item);
            return index + 1;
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
