package dev.bwdesigngroup.lint.designer.ui;

import dev.bwdesigngroup.lint.common.model.Category;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.designer.I18n;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.UIManager;

/**
 * The Problems list. Each finding row ends with a go-to arrow and, when the linter can fix it, a
 * lightbulb; double-click or Enter goes to the finding, Ctrl+. fixes it. Category headers fold
 * their group on click, Left and Right.
 */
public final class ProblemsList extends JList<ProblemRows.Row> {
    static final int ROW_HEIGHT = 22;
    static final int ZONE = 24;
    private static final int INDENT = 22;

    /** The parts of a row the mouse can act on. */
    enum Zone {
        ROW,
        GO_TO,
        FIX
    }

    private final DefaultListModel<ProblemRows.Row> model = new DefaultListModel<>();
    private final ProblemActions actions;
    private final Consumer<Category> onToggle;
    private int hoverIndex = -1;
    private Zone hoverZone = Zone.ROW;
    private boolean showResource = true;

    public ProblemsList(ProblemActions actions, Consumer<Category> onToggle) {
        this.actions = actions;
        this.onToggle = onToggle;
        setModel(model);
        setCellRenderer(new Renderer());
        setFixedCellHeight(ROW_HEIGHT);
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        setName("IgnitionLint.ProblemsList");
        Mouse mouse = new Mouse();
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        bindKeys();
    }

    /** Replaces the rows, keeping the selected finding selected when it is still there. */
    public void setRows(List<ProblemRows.Row> rows, boolean withResource) {
        ProblemRows.Row selected = getSelectedValue();
        String keep = keyOf(selected);
        showResource = withResource;
        model.clear();
        model.addAll(rows);
        if (keep != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (keep.equals(keyOf(rows.get(i)))) {
                    setSelectedIndex(i);
                    break;
                }
            }
        }
        hoverIndex = -1;
    }

    public int rowCount() {
        return model.size();
    }

    private static String keyOf(ProblemRows.Row row) {
        if (row instanceof ProblemRows.Item item) {
            Finding f = item.finding();
            return f.fingerprint() + "@" + f.file() + ":" + f.line();
        }
        if (row instanceof ProblemRows.Header h) {
            return "#" + h.category();
        }
        return null;
    }

    private Finding selectedFinding() {
        return getSelectedValue() instanceof ProblemRows.Item item ? item.finding() : null;
    }

    private void bindKeys() {
        bind("ignitionlint.goTo", KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), this::enter);
        bind(
                "ignitionlint.fix",
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_PERIOD, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()),
                () -> {
                    Finding f = selectedFinding();
                    if (f != null && f.isFixable()) {
                        actions.fix(f);
                    }
                });
        bind(
                "ignitionlint.collapse",
                KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0),
                () -> fold(false));
        bind("ignitionlint.expand", KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), () -> fold(true));
    }

    private void bind(String name, KeyStroke key, Runnable body) {
        getInputMap(JComponent.WHEN_FOCUSED).put(key, name);
        getActionMap()
                .put(
                        name,
                        new AbstractAction() {
                            @Override
                            public void actionPerformed(ActionEvent e) {
                                body.run();
                            }
                        });
    }

    private void enter() {
        ProblemRows.Row row = getSelectedValue();
        if (row instanceof ProblemRows.Item item) {
            actions.goTo(item.finding());
        } else if (row instanceof ProblemRows.Header h) {
            onToggle.accept(h.category());
        }
    }

    private void fold(boolean open) {
        if (getSelectedValue() instanceof ProblemRows.Header h && h.expanded() != open) {
            onToggle.accept(h.category());
        }
    }

    /** Which part of which row a point is on; index -1 when on no row. */
    private int indexAt(Point p) {
        int index = locationToIndex(p);
        if (index < 0) {
            return -1;
        }
        Rectangle bounds = getCellBounds(index, index);
        return bounds != null && bounds.contains(p) ? index : -1;
    }

    private Zone zoneAt(int index, Point p) {
        if (index < 0 || !(model.get(index) instanceof ProblemRows.Item item)) {
            return Zone.ROW;
        }
        int width = getWidth();
        if (p.x >= width - ZONE) {
            return Zone.GO_TO;
        }
        if (item.finding().isFixable() && p.x >= width - 2 * ZONE) {
            return Zone.FIX;
        }
        return Zone.ROW;
    }

    @Override
    public String getToolTipText(MouseEvent event) {
        int index = indexAt(event.getPoint());
        if (index < 0) {
            return null;
        }
        ProblemRows.Row row = model.get(index);
        if (!(row instanceof ProblemRows.Item item)) {
            return null;
        }
        Finding f = item.finding();
        Zone zone = zoneAt(index, event.getPoint());
        if (zone == Zone.GO_TO) {
            return I18n.get("tip.goto");
        }
        if (zone == Zone.FIX) {
            return fixTip(f);
        }
        StringBuilder b = new StringBuilder("<html>");
        b.append(escape(f.message()))
                .append("<br><span style='color:gray'>")
                .append(escape(f.code()))
                .append(' ')
                .append(escape(f.name()))
                .append("  ·  ")
                .append(escape(Locations.describe(f, true)))
                .append("</span>");
        if (f.fix() != null && f.fix().message() != null) {
            b.append("<br>")
                    .append(
                            escape(
                                    f.isFixable()
                                            ? fixTip(f)
                                            : I18n.get("tip.hint", f.fix().message())));
        }
        return b.append("</html>").toString();
    }

    static String fixTip(Finding f) {
        if (f.fix() == null) {
            return null;
        }
        if (!f.fix().isSafe() && f.fix().unsafeReason() != null) {
            return I18n.get("tip.fixUnsafe", f.fix().message(), f.fix().unsafeReason());
        }
        return I18n.get("tip.fix", f.fix().message());
    }

    static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private JPopupMenu popup(Finding f) {
        JPopupMenu menu = new JPopupMenu();
        menu.add(item(I18n.get("action.goto"), Icons.goTo(), () -> actions.goTo(f)));
        if (f.isFixable()) {
            String label =
                    f.fix().isSafe()
                            ? I18n.get("action.fix", f.fix().message())
                            : I18n.get("action.fixUnsafe", f.fix().message());
            menu.add(item(label, Icons.fix(), () -> actions.fix(f)));
        }
        if (actions.canSuppress(f)) {
            menu.add(item(I18n.get("action.suppress", f.code()), null, () -> actions.suppress(f)));
        }
        menu.addSeparator();
        menu.add(
                item(
                        I18n.get("action.copy"),
                        null,
                        () ->
                                Toolkit.getDefaultToolkit()
                                        .getSystemClipboard()
                                        .setContents(
                                                new StringSelection(
                                                        f.code()
                                                                + " "
                                                                + f.message()
                                                                + " ("
                                                                + Locations.describe(f, true)
                                                                + ")"),
                                                null)));
        menu.add(item(I18n.get("action.rule", f.code()), null, () -> actions.showRule(f)));
        return menu;
    }

    private static JMenuItem item(String text, Icon icon, Runnable body) {
        JMenuItem item = new JMenuItem(text, icon);
        item.addActionListener(e -> body.run());
        return item;
    }

    private final class Mouse extends MouseAdapter {
        @Override
        public void mouseMoved(MouseEvent e) {
            int index = indexAt(e.getPoint());
            Zone zone = zoneAt(index, e.getPoint());
            if (index != hoverIndex || zone != hoverZone) {
                repaintRow(hoverIndex);
                hoverIndex = index;
                hoverZone = zone;
                repaintRow(hoverIndex);
            }
            setCursor(
                    zone == Zone.ROW
                            ? Cursor.getDefaultCursor()
                            : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        public void mouseExited(MouseEvent e) {
            repaintRow(hoverIndex);
            hoverIndex = -1;
            hoverZone = Zone.ROW;
            setCursor(Cursor.getDefaultCursor());
        }

        @Override
        public void mousePressed(MouseEvent e) {
            maybePopup(e);
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            maybePopup(e);
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            if (e.getButton() != MouseEvent.BUTTON1) {
                return;
            }
            int index = indexAt(e.getPoint());
            if (index < 0) {
                return;
            }
            ProblemRows.Row row = model.get(index);
            if (row instanceof ProblemRows.Header h) {
                onToggle.accept(h.category());
                return;
            }
            Finding f = ((ProblemRows.Item) row).finding();
            Zone zone = zoneAt(index, e.getPoint());
            if (zone == Zone.GO_TO || (zone == Zone.ROW && e.getClickCount() == 2)) {
                actions.goTo(f);
            } else if (zone == Zone.FIX) {
                actions.fix(f);
            }
        }

        private void maybePopup(MouseEvent e) {
            if (!e.isPopupTrigger()) {
                return;
            }
            int index = indexAt(e.getPoint());
            if (index >= 0 && model.get(index) instanceof ProblemRows.Item item) {
                setSelectedIndex(index);
                popup(item.finding()).show(ProblemsList.this, e.getX(), e.getY());
            }
        }
    }

    private void repaintRow(int index) {
        if (index >= 0 && index < model.size()) {
            Rectangle r = getCellBounds(index, index);
            if (r != null) {
                repaint(r);
            }
        }
    }

    /** Paints a row: chevron and title for headers; icon, message, place, code and actions. */
    private final class Renderer extends JComponent implements ListCellRenderer<ProblemRows.Row> {
        private ProblemRows.Row row;
        private boolean selected;
        private boolean hover;
        private int index;

        @Override
        public Component getListCellRendererComponent(
                JList<? extends ProblemRows.Row> list,
                ProblemRows.Row value,
                int index,
                boolean isSelected,
                boolean cellHasFocus) {
            this.row = value;
            this.index = index;
            this.selected = isSelected;
            this.hover = index == hoverIndex;
            setFont(list.getFont());
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(
                        RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color background = background();
                if (background != null) {
                    g2.setColor(background);
                    g2.fillRect(0, 0, getWidth(), getHeight());
                }
                if (row instanceof ProblemRows.Header h) {
                    paintHeader(g2, h);
                } else if (row instanceof ProblemRows.Item item) {
                    paintItem(g2, item.finding());
                }
            } finally {
                g2.dispose();
            }
        }

        private Color background() {
            if (selected) {
                return UIManager.getColor("List.selectionBackground");
            }
            if (hover) {
                Color bg = ProblemsList.this.getBackground();
                Color sel = UIManager.getColor("List.selectionBackground");
                return sel == null || bg == null ? null : blend(bg, sel, 0.18f);
            }
            return null;
        }

        private Color foreground() {
            Color c =
                    selected
                            ? UIManager.getColor("List.selectionForeground")
                            : ProblemsList.this.getForeground();
            return c == null ? Color.BLACK : c;
        }

        private Color muted() {
            Color fg = foreground();
            Color bg = ProblemsList.this.getBackground();
            return selected || bg == null ? fg : blend(bg, fg, 0.55f);
        }

        private int baseline(FontMetrics fm) {
            return (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
        }

        private void paintHeader(Graphics2D g, ProblemRows.Header h) {
            g.setColor(muted());
            Path2D chevron = new Path2D.Float();
            int cx = 10;
            int cy = getHeight() / 2;
            if (h.expanded()) {
                chevron.moveTo(cx - 4, cy - 2);
                chevron.lineTo(cx + 4, cy - 2);
                chevron.lineTo(cx, cy + 3);
            } else {
                chevron.moveTo(cx - 2, cy - 4);
                chevron.lineTo(cx + 3, cy);
                chevron.lineTo(cx - 2, cy + 4);
            }
            chevron.closePath();
            g.fill(chevron);
            Icons.severity(h.worst()).paintIcon(this, g, INDENT, (getHeight() - 16) / 2);
            Font bold = getFont().deriveFont(Font.BOLD);
            g.setFont(bold);
            FontMetrics fm = g.getFontMetrics();
            int x = INDENT + 22;
            g.setColor(foreground());
            g.drawString(h.category().title(), x, baseline(fm));
            x += fm.stringWidth(h.category().title()) + 8;
            g.setFont(getFont());
            g.setColor(muted());
            g.drawString(Integer.toString(h.count()), x, baseline(g.getFontMetrics()));
        }

        private void paintItem(Graphics2D g, Finding f) {
            int width = getWidth();
            int iconY = (getHeight() - 16) / 2;
            int x = INDENT + 16;
            Icons.severity(f.severity()).paintIcon(this, g, x, iconY);
            x += 22;

            boolean active = hover || selected;
            int right = width - ZONE;
            paintZoneIcon(
                    g,
                    active && hoverZone == Zone.GO_TO && hover ? Icons.goToHover() : Icons.goTo(),
                    right,
                    iconY,
                    active);
            if (f.isFixable()) {
                right -= ZONE;
                paintZoneIcon(
                        g,
                        hover && hoverZone == Zone.FIX ? Icons.fixHover() : Icons.fix(),
                        right,
                        iconY,
                        active);
            }

            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            int base = baseline(fm);
            String code = f.code() == null ? "" : f.code();
            int codeWidth = fm.stringWidth(code);
            int codeX = right - 8 - codeWidth;
            g.setColor(muted());
            g.drawString(code, codeX, base);

            int available = codeX - 12 - x;
            String message = f.message() == null ? "" : f.message();
            String place = Locations.describe(f, showResource);
            int messageWidth = fm.stringWidth(message);
            int placeWidth = fm.stringWidth(place);
            int gap = 14;
            if (messageWidth + gap + placeWidth > available) {
                int messageRoom =
                        Math.max(
                                available - gap - Math.min(placeWidth, available / 3),
                                available / 2);
                message = ellipsize(message, fm, messageRoom);
                messageWidth = fm.stringWidth(message);
                place = ellipsize(place, fm, Math.max(0, available - messageWidth - gap));
            }
            g.setColor(foreground());
            g.drawString(message, x, base);
            if (!place.isEmpty()) {
                g.setColor(muted());
                g.drawString(place, x + messageWidth + gap, base);
            }
        }

        private void paintZoneIcon(Graphics2D g, Icon icon, int x, int y, boolean visible) {
            if (!visible) {
                // Shown dim on every row so the actions are always findable, brighter on hover.
                Graphics2D dim = (Graphics2D) g.create();
                dim.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
                icon.paintIcon(this, dim, x + (ZONE - icon.getIconWidth()) / 2, y);
                dim.dispose();
                return;
            }
            icon.paintIcon(this, g, x + (ZONE - icon.getIconWidth()) / 2, y);
        }
    }

    static String ellipsize(String text, FontMetrics fm, int width) {
        if (width <= 0) {
            return "";
        }
        if (fm.stringWidth(text) <= width) {
            return text;
        }
        String dots = "…";
        int end = text.length();
        while (end > 0 && fm.stringWidth(text.substring(0, end)) + fm.stringWidth(dots) > width) {
            end--;
        }
        return end == 0 ? "" : text.substring(0, end) + dots;
    }

    static Color blend(Color a, Color b, float t) {
        return new Color(
                Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }
}
