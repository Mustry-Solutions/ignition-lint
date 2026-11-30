package dev.bwdesigngroup.lint.designer.ui;

import com.jidesoft.docking.DockContext;
import com.jidesoft.docking.DockableFrame;
import dev.bwdesigngroup.lint.common.model.Category;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.Counts;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.LintClient;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.prefs.Preferences;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * The Problems panel, docked under the workspace like the Output Console: the findings of the
 * resource being edited or of the whole project, grouped by category.
 */
public final class ProblemsFrame extends DockableFrame {
    public static final String KEY = "ignition-lint.problems";
    private static final int AUTO_COLLAPSE_ABOVE = 60;
    private static final String CARD_LIST = "list";
    private static final String CARD_EMPTY = "empty";

    /** The resource the user is editing, for the Current scope. */
    public interface CurrentResource {
        /** The project files of the edited resource; empty when nothing is open. */
        Set<String> files();

        /** How the edited resource is named, e.g. {@code general.audit}; null when none. */
        String name();

        void addListener(Runnable listener);
    }

    private final LintClient client;
    private final CurrentResource current;
    private final ProblemActions actions;
    private final Preferences prefs;

    private final JToggleButton currentScope = new JToggleButton(I18n.get("scope.current"));
    private final JToggleButton projectScope = new JToggleButton(I18n.get("scope.project"));
    private final JToggleButton errors = severityToggle(Severity.ERROR, "filter.errors");
    private final JToggleButton warnings = severityToggle(Severity.WARNING, "filter.warnings");
    private final JToggleButton infos = severityToggle(Severity.INFO, "filter.infos");
    private final JTextField filter = new FilterField(I18n.get("filter.placeholder"), 14);
    private final JButton fixAll = new JButton(I18n.get("fixAll"), Icons.fix());
    private final JButton relint = new JButton(Icons.refresh());
    private final JLabel banner = new JLabel();
    private final JLabel empty = new JLabel("", SwingConstants.CENTER);
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final ProblemsList list;
    private final Set<Category> collapsed = EnumSet.noneOf(Category.class);
    private final Set<Category> expanded = EnumSet.noneOf(Category.class);
    private List<Finding> visible = List.of();

    public ProblemsFrame(LintClient client, CurrentResource current, ProblemActions actions) {
        super(KEY, Icons.panel());
        this.client = client;
        this.current = current;
        this.actions = actions;
        this.prefs = Preferences.userNodeForPackage(ProblemsFrame.class);
        this.list = new ProblemsList(actions, this::toggle);

        setTitle(I18n.get("problems.title"));
        setTabTitle(I18n.get("problems.title"));
        setSideTitle(I18n.get("problems.title"));
        setToolTipText(I18n.get("problems.tooltip"));
        setInitMode(DockContext.STATE_HIDDEN);
        setInitSide(DockContext.DOCK_SIDE_SOUTH);
        setInitIndex(1);
        setAvailableButtons(DockContext.MODE_ALL);
        setPreferredSize(new Dimension(900, 220));
        setDockedHeight(220);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(toolbar(), BorderLayout.NORTH);
        JPanel center = new JPanel(new BorderLayout());
        banner.setIcon(Icons.severity(Severity.WARNING));
        banner.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        banner.setVisible(false);
        center.add(banner, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        body.add(scroll, CARD_LIST);
        empty.setForeground(Icons.MUTED);
        body.add(empty, CARD_EMPTY);
        center.add(body, BorderLayout.CENTER);
        getContentPane().add(center, BorderLayout.CENTER);

        client.addListener(this::refresh);
        current.addListener(
                () -> {
                    if (currentScope.isSelected()) {
                        refresh();
                    }
                });
        refresh();
    }

    private JComponent toolbar() {
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        bar.setRollover(true);
        bar.setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 4));
        ButtonGroup scope = new ButtonGroup();
        scope.add(currentScope);
        scope.add(projectScope);
        currentScope.setToolTipText(I18n.get("scope.current.tooltip"));
        projectScope.setToolTipText(I18n.get("scope.project.tooltip"));
        currentScope.setName("IgnitionLint.ScopeCurrent");
        projectScope.setName("IgnitionLint.ScopeProject");
        if ("current".equals(prefs.get("scope", "project"))) {
            currentScope.setSelected(true);
        } else {
            projectScope.setSelected(true);
        }
        currentScope.addActionListener(e -> scopeChanged("current"));
        projectScope.addActionListener(e -> scopeChanged("project"));
        bar.add(currentScope);
        bar.add(projectScope);
        bar.addSeparator();
        bar.add(errors);
        bar.add(warnings);
        bar.add(infos);
        bar.add(Box.createHorizontalGlue());
        filter.addFocusListener(
                new java.awt.event.FocusAdapter() {
                    @Override
                    public void focusGained(java.awt.event.FocusEvent e) {
                        filter.repaint();
                    }

                    @Override
                    public void focusLost(java.awt.event.FocusEvent e) {
                        filter.repaint();
                    }
                });
        filter.setMaximumSize(new Dimension(220, filter.getPreferredSize().height));
        filter.setName("IgnitionLint.Filter");
        filter.getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            @Override
                            public void insertUpdate(DocumentEvent e) {
                                refresh();
                            }

                            @Override
                            public void removeUpdate(DocumentEvent e) {
                                refresh();
                            }

                            @Override
                            public void changedUpdate(DocumentEvent e) {
                                refresh();
                            }
                        });
        bar.add(filter);
        bar.add(Box.createHorizontalStrut(6));
        fixAll.setName("IgnitionLint.FixAll");
        fixAll.addActionListener(e -> fixAllVisible());
        bar.add(fixAll);
        relint.setToolTipText(I18n.get("relint.tooltip"));
        relint.setName("IgnitionLint.Relint");
        relint.addActionListener(e -> client.refreshSaved(true));
        bar.add(relint);
        return bar;
    }

    private JToggleButton severityToggle(Severity severity, String key) {
        JToggleButton b = new JToggleButton("0", Icons.severity(severity), true);
        b.setName("IgnitionLint.Severity." + severity.wireName());
        b.setToolTipText(I18n.get("filter.tooltip", I18n.get(key)));
        b.addActionListener(e -> refresh());
        return b;
    }

    private void scopeChanged(String scope) {
        prefs.put("scope", scope);
        refresh();
    }

    private void toggle(Category category) {
        boolean open = isOpen(category);
        if (open) {
            expanded.remove(category);
            collapsed.add(category);
        } else {
            collapsed.remove(category);
            expanded.add(category);
        }
        refresh();
    }

    private boolean isOpen(Category category) {
        for (int i = 0; i < list.rowCount(); i++) {
            if (list.getModel().getElementAt(i) instanceof ProblemRows.Header h
                    && h.category() == category) {
                return h.expanded();
            }
        }
        return false;
    }

    /** Shows the panel (docked where the user last had it). */
    public void reveal() {
        if (getDockingManager() != null) {
            getDockingManager().showFrame(KEY);
        }
    }

    /** Rebuilds the list from the client's findings and the panel's filters. */
    public void refresh() {
        boolean currentOnly = currentScope.isSelected();
        Set<String> files = currentOnly ? current.files() : null;
        String text = filter.getText().trim().toLowerCase(Locale.ROOT);
        List<Finding> scoped = new ArrayList<>();
        for (Finding f : client.findings()) {
            if (files != null && !files.contains(LintClient.fileOf(f))) {
                continue;
            }
            if (!text.isEmpty() && !matches(f, text)) {
                continue;
            }
            scoped.add(f);
        }
        Counts counts = Counts.of(scoped);
        errors.setText(Integer.toString(counts.errors()));
        warnings.setText(Integer.toString(counts.warnings()));
        infos.setText(Integer.toString(counts.infos()));
        // the linter rarely reports info; the toggle shows when there is some, or when it hides
        // some
        infos.setVisible(counts.infos() > 0 || !infos.isSelected());

        List<Finding> shown = new ArrayList<>(scoped.size());
        for (Finding f : scoped) {
            if (shows(f.severity())) {
                shown.add(f);
            }
        }
        visible = shown;
        int safe = (int) shown.stream().filter(Finding::hasSafeFix).count();
        fixAll.setVisible(safe > 0);
        fixAll.setToolTipText(I18n.get("fixAll.tooltip", safe));

        String error = client.error();
        banner.setVisible(error != null && client.isReady());
        banner.setText(error == null ? "" : error.lines().findFirst().orElse(error));
        banner.setToolTipText(error);
        relint.setEnabled(!client.isBusy());

        list.setRows(
                ProblemRows.build(shown, collapsed, expanded, AUTO_COLLAPSE_ABOVE), !currentOnly);
        String emptyText = emptyText(currentOnly, files, scoped.isEmpty(), text.isEmpty());
        if (emptyText != null) {
            empty.setText(emptyText);
            empty.setFont(empty.getFont().deriveFont(Font.PLAIN));
            cards.show(body, CARD_EMPTY);
        } else {
            cards.show(body, CARD_LIST);
        }
    }

    private String emptyText(
            boolean currentOnly, Set<String> files, boolean noneInScope, boolean noTextFilter) {
        if (!visible.isEmpty()) {
            return null;
        }
        if (client.status() != null && !client.status().available()) {
            return I18n.get("empty.unavailable", client.status().reason());
        }
        if (!client.isReady()) {
            return I18n.get("empty.loading");
        }
        if (currentOnly && (files == null || files.isEmpty())) {
            return I18n.get("empty.noResource");
        }
        if (!noneInScope || !noTextFilter) {
            return I18n.get("empty.filtered");
        }
        return currentOnly
                ? I18n.get("empty.clean.current", current.name())
                : I18n.get("empty.clean.project");
    }

    private boolean shows(Severity severity) {
        return switch (severity) {
            case ERROR -> errors.isSelected();
            case WARNING -> warnings.isSelected();
            default -> infos.isSelected();
        };
    }

    private static boolean matches(Finding f, String text) {
        return contains(f.message(), text)
                || contains(f.code(), text)
                || contains(f.name(), text)
                || contains(Locations.resource(f), text)
                || contains(f.nodePath(), text);
    }

    private static boolean contains(String s, String text) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(text);
    }

    private void fixAllVisible() {
        List<Finding> safe = visible.stream().filter(Finding::hasSafeFix).toList();
        if (!safe.isEmpty()) {
            actions.fixAll(safe);
        }
    }
}
