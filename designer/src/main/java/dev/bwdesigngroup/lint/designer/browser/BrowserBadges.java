package dev.bwdesigngroup.lint.designer.browser;

import com.inductiveautomation.ignition.client.icons.VectorIcon;
import com.inductiveautomation.ignition.client.util.gui.tree.Badge;
import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.IgnitionDesigner;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractResourceNavTreeNode;
import com.inductiveautomation.ignition.designer.navtree.model.BadgeTreeCellRenderer;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.LintClient;
import dev.bwdesigngroup.lint.designer.ProjectFiles;
import dev.bwdesigngroup.lint.designer.ui.Icons;
import java.awt.Component;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JTree;
import javax.swing.tree.TreeCellRenderer;
import org.slf4j.LoggerFactory;

/**
 * Marks Project Browser resources that have errors or warnings with a badge, next to the Designer's
 * own inherited, overridden and in-use badges. The tooltip says how many.
 */
public final class BrowserBadges {
    private final DesignerContext context;
    private final LintClient client;
    private final Runnable onFindings = this::recount;
    private final PropertyChangeListener rendererReset = e -> install();
    private JTree tree;
    private Map<ResourcePath, int[]> counts = Map.of();
    private Badge errorBadge;
    private Badge warningBadge;

    public BrowserBadges(DesignerContext context, LintClient client) {
        this.context = context;
        this.client = client;
    }

    public void start() {
        if (!(context.getFrame() instanceof IgnitionDesigner designer)
                || designer.getNavTreePanel() == null) {
            return;
        }
        VectorIcon error = Icons.badge(Severity.ERROR);
        VectorIcon warning = Icons.badge(Severity.WARNING);
        if (error == null || warning == null) {
            return;
        }
        errorBadge = new Badge(error, "");
        warningBadge = new Badge(warning, "");
        tree = designer.getNavTreePanel().getTree();
        install();
        tree.addPropertyChangeListener(JTree.CELL_RENDERER_PROPERTY, rendererReset);
        client.addListener(onFindings);
        recount();
    }

    public void stop() {
        client.removeListener(onFindings);
        if (tree != null) {
            tree.removePropertyChangeListener(JTree.CELL_RENDERER_PROPERTY, rendererReset);
            if (tree.getCellRenderer() instanceof Badging badging) {
                tree.setCellRenderer(badging.delegate);
            }
            tree.repaint();
        }
    }

    private void install() {
        TreeCellRenderer current = tree.getCellRenderer();
        if (current != null && !(current instanceof Badging)) {
            tree.setCellRenderer(new Badging(current));
        }
    }

    private void recount() {
        Map<ResourcePath, int[]> next = new HashMap<>();
        for (Finding f : client.findings()) {
            if (f.severity() == Severity.INFO) {
                continue;
            }
            ResourcePath path = ProjectFiles.resourcePath(f);
            if (path != null) {
                int[] c = next.computeIfAbsent(path, p -> new int[2]);
                c[f.severity() == Severity.ERROR ? 0 : 1]++;
            }
        }
        counts = next;
        if (tree != null) {
            tree.repaint();
        }
    }

    /** The Designer's renderer, with one more badge for resources with findings. */
    private final class Badging implements TreeCellRenderer {
        final TreeCellRenderer delegate;

        Badging(TreeCellRenderer delegate) {
            this.delegate = delegate;
        }

        @Override
        public Component getTreeCellRendererComponent(
                JTree tree,
                Object value,
                boolean selected,
                boolean expanded,
                boolean leaf,
                int row,
                boolean hasFocus) {
            Component c =
                    delegate.getTreeCellRendererComponent(
                            tree, value, selected, expanded, leaf, row, hasFocus);
            try {
                if (c instanceof BadgeTreeCellRenderer badges
                        && value instanceof AbstractResourceNavTreeNode node) {
                    int[] n = counts.get(node.getResourcePath());
                    if (n != null) {
                        Badge badge = (n[0] > 0 ? errorBadge : warningBadge).derive(tooltip(n));
                        badges.addBadge(badge, selected);
                    }
                }
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Badges")
                        .debug("Badge not drawn", e);
            }
            return c;
        }
    }

    private static String tooltip(int[] n) {
        List<String> parts = new ArrayList<>();
        if (n[0] > 0) {
            parts.add(I18n.get("badge.errors", n[0]));
        }
        if (n[1] > 0) {
            parts.add(I18n.get("badge.warnings", n[1]));
        }
        return I18n.get("badge.tooltip", String.join(", ", parts));
    }
}
