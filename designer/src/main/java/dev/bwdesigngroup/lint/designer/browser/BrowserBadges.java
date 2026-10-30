package dev.bwdesigngroup.lint.designer.browser;

import com.inductiveautomation.ignition.client.icons.VectorIcon;
import com.inductiveautomation.ignition.client.util.gui.tree.Badge;
import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.IgnitionDesigner;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractNavTreeNode;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JTree;
import javax.swing.Timer;
import javax.swing.event.TreeModelEvent;
import javax.swing.event.TreeModelListener;
import javax.swing.tree.TreeCellRenderer;
import javax.swing.tree.TreeModel;
import org.slf4j.LoggerFactory;

/**
 * Marks Project Browser resources that have errors or warnings with a badge, next to the Designer's
 * own inherited, overridden and in-use badges. The tooltip says how many. A collapsed folder with
 * errors somewhere below it carries the error badge too; warnings stay on their resources.
 */
public final class BrowserBadges {
    private final DesignerContext context;
    private final LintClient client;
    private final Runnable onFindings = this::recount;
    private final PropertyChangeListener rendererReset = e -> install();
    private final PropertyChangeListener modelReset = e -> watchModel();
    private final Timer rollUpLater = new Timer(200, e -> rollUp());
    private final TreeModelListener structure =
            new TreeModelListener() {
                @Override
                public void treeNodesChanged(TreeModelEvent e) {}

                @Override
                public void treeNodesInserted(TreeModelEvent e) {
                    rollUpLater.restart();
                }

                @Override
                public void treeNodesRemoved(TreeModelEvent e) {
                    rollUpLater.restart();
                }

                @Override
                public void treeStructureChanged(TreeModelEvent e) {
                    rollUpLater.restart();
                }
            };
    private JTree tree;
    private TreeModel model;
    private Map<ResourcePath, int[]> counts = Map.of();
    /** Folders by node, with how many resources below them have errors. */
    private Map<Object, Integer> errorFolders = Map.of();
    /** What each node's badge showed at the last walk. */
    private Map<Object, String> shown = new IdentityHashMap<>();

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
        tree.addPropertyChangeListener(JTree.TREE_MODEL_PROPERTY, modelReset);
        rollUpLater.setRepeats(false);
        watchModel();
        client.addListener(onFindings);
        recount();
    }

    public void stop() {
        client.removeListener(onFindings);
        rollUpLater.stop();
        if (model != null) {
            model.removeTreeModelListener(structure);
            model = null;
        }
        if (tree != null) {
            tree.removePropertyChangeListener(JTree.CELL_RENDERER_PROPERTY, rendererReset);
            tree.removePropertyChangeListener(JTree.TREE_MODEL_PROPERTY, modelReset);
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
        rollUp();
    }

    private void watchModel() {
        if (model != null) {
            model.removeTreeModelListener(structure);
        }
        model = tree.getModel();
        if (model != null) {
            model.addTreeModelListener(structure);
        }
        rollUpLater.restart();
    }

    /**
     * Finds the folders with errors below them, walking the tree once. A folder whose children the
     * Designer has not loaded yet is counted by resource path instead. When a badge changed, the
     * tree measures its rows again: it caches each row's width, and a badge added to a row that was
     * measured without one would be cut off.
     */
    private void rollUp() {
        Map<Object, Integer> folders = new IdentityHashMap<>();
        Map<Object, String> now = new IdentityHashMap<>();
        TreeModel m = tree == null ? null : tree.getModel();
        Map<ResourcePath, Integer> byPath = errorsBelowPaths();
        if (m != null && m.getRoot() != null) {
            // post-order: a node is done once all of its children are
            Map<Object, List<Object>> kids = new IdentityHashMap<>();
            Deque<Object> todo = new ArrayDeque<>();
            Deque<Object> done = new ArrayDeque<>();
            todo.push(m.getRoot());
            while (!todo.isEmpty()) {
                Object node = todo.pop();
                done.push(node);
                List<Object> children = children(m, node);
                kids.put(node, children);
                children.forEach(todo::push);
            }
            Map<Object, Integer> below = new IdentityHashMap<>();
            for (Object node : done) {
                int errors = 0;
                for (Object child : kids.get(node)) {
                    errors += below.getOrDefault(child, 0) + (ownErrors(child) > 0 ? 1 : 0);
                }
                if (node instanceof AbstractResourceNavTreeNode r && r.getResourcePath() != null) {
                    errors = Math.max(errors, byPath.getOrDefault(r.getResourcePath(), 0));
                }
                below.put(node, errors);
                if (errors > 0 && !m.isLeaf(node)) {
                    folders.put(node, errors);
                }
                String badge = badgeOf(node, folders.get(node));
                if (badge != null) {
                    now.put(node, badge);
                }
            }
        }
        errorFolders = folders;
        boolean changed = !now.equals(shown);
        shown = now;
        if (tree == null) {
            return;
        }
        if (changed && tree.getCellRenderer() instanceof Badging badging) {
            // a new renderer makes the tree's UI drop its cached row sizes
            tree.setCellRenderer(new Badging(badging.delegate));
        }
        tree.repaint();
    }

    /** What a node's badge says, or null when it has none. */
    private String badgeOf(Object node, Integer errorsBelow) {
        int[] n =
                node instanceof AbstractResourceNavTreeNode r
                        ? counts.get(r.getResourcePath())
                        : null;
        if (n != null) {
            return n[0] + "/" + n[1];
        }
        return errorsBelow == null ? null : "below " + errorsBelow;
    }

    /**
     * A node's children. The model has only the children the Designer has loaded; a grouping node
     * (Scripting, Perspective) loads its few children here so it rolls up before it is first
     * expanded. Resource folders below it are counted by path, so they stay unloaded.
     */
    private static List<Object> children(TreeModel m, Object node) {
        List<Object> out = new ArrayList<>();
        if (node instanceof AbstractNavTreeNode n && isGrouping(node)) {
            for (int i = 0, count = n.getChildCount(); i < count; i++) {
                out.add(n.getChildAt(i));
            }
        } else {
            for (int i = 0, count = m.getChildCount(node); i < count; i++) {
                out.add(m.getChild(node, i));
            }
        }
        return out;
    }

    /** A node that stands for no resource folder of its own: the root, Scripting, Perspective. */
    private static boolean isGrouping(Object node) {
        if (node instanceof AbstractResourceNavTreeNode r) {
            ResourcePath path = r.getResourcePath();
            return path == null || path.isModuleFolder();
        }
        return true;
    }

    /** For each folder path, how many resources below it have errors. */
    private Map<ResourcePath, Integer> errorsBelowPaths() {
        Map<ResourcePath, Integer> byPath = new HashMap<>();
        for (Map.Entry<ResourcePath, int[]> e : counts.entrySet()) {
            if (e.getValue()[0] == 0) {
                continue;
            }
            // up to the module root (the Scripting or Perspective node), whose getParent() throws
            ResourcePath p = e.getKey();
            while (!p.isModuleFolder()) {
                p = p.getParent();
                byPath.merge(p, 1, Integer::sum);
            }
        }
        return byPath;
    }

    private int ownErrors(Object node) {
        if (node instanceof AbstractResourceNavTreeNode r) {
            int[] n = counts.get(r.getResourcePath());
            return n == null ? 0 : n[0];
        }
        return 0;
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
                if (c instanceof BadgeTreeCellRenderer badges) {
                    int[] n =
                            value instanceof AbstractResourceNavTreeNode node
                                    ? counts.get(node.getResourcePath())
                                    : null;
                    Integer below = expanded || leaf ? null : errorFolders.get(value);
                    if (n != null) {
                        Badge badge = (n[0] > 0 ? errorBadge : warningBadge).derive(tooltip(n));
                        badges.addBadge(badge, selected);
                    } else if (below != null) {
                        badges.addBadge(
                                errorBadge.derive(I18n.get("badge.folder", below)), selected);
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
