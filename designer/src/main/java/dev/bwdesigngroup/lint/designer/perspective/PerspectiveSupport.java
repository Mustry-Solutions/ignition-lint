package dev.bwdesigngroup.lint.designer.perspective;

import com.inductiveautomation.ignition.client.jsonedit.JsonEditor;
import com.inductiveautomation.ignition.client.jsonedit.NodeEditor;
import com.inductiveautomation.ignition.common.JsonPath;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceId;
import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.common.tags.config.model.TagReferenceLocation;
import com.inductiveautomation.ignition.designer.IgnitionDesigner;
import com.inductiveautomation.ignition.designer.WorkspaceManager;
import com.inductiveautomation.ignition.designer.location.Location;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.perspective.common.api.PropertyType;
import com.inductiveautomation.perspective.common.config.CustomMethodConfig;
import com.inductiveautomation.perspective.common.config.MessageHandlerConfig;
import com.inductiveautomation.perspective.common.config.ViewConfig;
import com.inductiveautomation.perspective.designer.DesignerHook;
import com.inductiveautomation.perspective.designer.model.ComponentStructure;
import com.inductiveautomation.perspective.designer.model.ViewStructure;
import com.inductiveautomation.perspective.designer.workspace.ViewResourceEditor;
import com.inductiveautomation.perspective.designer.workspace.ViewWorkspace;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.ActionNode;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.BindingNode;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.ConfigTreeTableNode;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.ConfigurationParser;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.CustomMethodNode;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.ExtensionFunctionNode;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.MessageHandlerNode;
import com.inductiveautomation.perspective.designer.workspace.configexplorer.PropertyChangeNode;
import com.inductiveautomation.perspective.designer.workspace.propertyeditor.ComponentScopeEditor;
import com.inductiveautomation.perspective.designer.workspace.propertyeditor.PropertyEditorFrame;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.common.ViewNodePath;
import dev.bwdesigngroup.lint.designer.PerspectiveBridge;
import java.awt.AWTEvent;
import java.awt.Color;
import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.swing.JComponent;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;
import org.jdesktop.swingx.treetable.TreeTableNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Perspective's own editors for the module. Going to a finding opens the view, selects the
 * component and shows its property in the Property Editor; a binding, change script, event action,
 * message handler or custom method opens the editor the Configuration Explorer would open. The
 * selected view is committed when the user pauses editing it, so its unsaved state is linted.
 *
 * <p>Created by {@link PerspectiveBridge#create} only when the Perspective module is installed.
 */
public final class PerspectiveSupport implements PerspectiveBridge {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Perspective");
    private static final int READY_POLL_MS = 150;
    private static final int READY_TIMEOUT_MS = 15_000;

    /** Quiet time after the last input before the selected view is committed. */
    private static final int IDLE_MS = 1_500;

    private final DesignerContext context;
    private final ExecutorService commits =
            Executors.newSingleThreadExecutor(
                    r -> {
                        Thread t = new Thread(r, "IgnitionLint-view-commit");
                        t.setDaemon(true);
                        return t;
                    });
    private final AWTEventListener input = e -> inputSeen();
    private Timer idle;
    private volatile long lastInput;
    private ViewResourceEditor touched;

    public PerspectiveSupport(DesignerContext context) {
        this.context = context;
    }

    @Override
    public boolean isView(ResourcePath path) {
        return ViewConfig.RESOURCE_TYPE.equals(path.getResourceType());
    }

    @Override
    public void commitIfOpen(ResourcePath view) {
        ViewResourceEditor editor = editor(workspace(), view);
        if (editor != null) {
            editor.commit();
        }
    }

    @Override
    public void startIdleCommits() {
        Toolkit.getDefaultToolkit()
                .addAWTEventListener(input, AWTEvent.KEY_EVENT_MASK | AWTEvent.MOUSE_EVENT_MASK);
        idle = new Timer(500, e -> commitWhenIdle());
        idle.start();
    }

    @Override
    public void stop() {
        Toolkit.getDefaultToolkit().removeAWTEventListener(input);
        if (idle != null) {
            idle.stop();
        }
        commits.shutdownNow();
    }

    private ViewWorkspace workspace() {
        return DesignerHook.get(context).getWorkspace();
    }

    /** Any key or mouse event while a view is the selected editor may change it. */
    private void inputSeen() {
        lastInput = System.currentTimeMillis();
        ViewWorkspace workspace = workspace();
        if (workspace != null
                && context.getFrame() instanceof IgnitionDesigner designer
                && designer.getWorkspace().getSelectedWorkspace() == workspace
                && workspace.getSelectedEditor() instanceof ViewResourceEditor editor) {
            touched = editor;
        }
    }

    /**
     * Commits the view the user worked in once input has stopped, unless a text field still has the
     * focus (committing stops a property edit in progress). The editor skips the commit when
     * nothing changed.
     */
    private void commitWhenIdle() {
        ViewResourceEditor editor = touched;
        if (editor == null || System.currentTimeMillis() - lastInput < IDLE_MS) {
            return;
        }
        Component focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        if (focus instanceof JTextComponent) {
            return;
        }
        touched = null;
        commits.execute(
                () -> {
                    try {
                        editor.commit();
                    } catch (RuntimeException e) {
                        logger.debug("Idle commit of {} failed", editor.getResourcePath(), e);
                    }
                });
    }

    @Override
    public void locate(ResourcePath path) {
        DesignerHook hook = DesignerHook.get(context);
        hook.locate(
                new Location(
                        TagReferenceLocation.builder(new ResourceId(context.getProjectName(), path))
                                .build()));
    }

    @Override
    public void goToView(ResourcePath path, String nodePath) {
        ViewWorkspace workspace = DesignerHook.get(context).getWorkspace();
        context.getUIEventBus().post(new WorkspaceManager.SelectWorkspaceEvent(workspace.getKey()));
        workspace.open(path);
        ViewNodePath node = ViewNodePath.parse(nodePath);
        if (node == null) {
            return;
        }
        long deadline = System.currentTimeMillis() + READY_TIMEOUT_MS;
        Timer poll = new Timer(READY_POLL_MS, null);
        poll.addActionListener(
                e -> {
                    ViewResourceEditor editor = editor(workspace, path);
                    if (editor != null && editor.getStructure() != null) {
                        poll.stop();
                        try {
                            goTo(workspace, editor, path, node);
                        } catch (RuntimeException | LinkageError ex) {
                            logger.debug("Could not go to {} in {}", nodePath, path, ex);
                        }
                    } else if (System.currentTimeMillis() > deadline) {
                        poll.stop();
                    }
                });
        poll.start();
    }

    private static ViewResourceEditor editor(ViewWorkspace workspace, ResourcePath path) {
        return workspace
                .findEditor(path)
                .filter(ViewResourceEditor.class::isInstance)
                .map(ViewResourceEditor.class::cast)
                .orElse(null);
    }

    private void goTo(
            ViewWorkspace workspace,
            ViewResourceEditor editor,
            ResourcePath path,
            ViewNodePath node) {
        String structurePath = componentPath(editor.getStructure(), node.componentNames());
        Runnable then =
                () -> {
                    if (node.element() != null) {
                        ConfigTreeTableNode target = configNode(path, node);
                        if (target != null) {
                            target.select(workspace);
                            return;
                        }
                    }
                    if (node.property() != null) {
                        // The Property Editor fills in once the selection reaches it.
                        Timer later = new Timer(300, e -> revealProperty(workspace, node));
                        later.setRepeats(false);
                        later.start();
                    }
                };
        if (structurePath == null) {
            then.run();
            return;
        }
        editor.getBridge().setSelection(List.of(structurePath));
        whenSelected(editor, structurePath, then);
    }

    /**
     * Runs {@code then} once the view's selection is {@code structurePath}: the selection travels
     * through the browser, and Perspective's editors read it when they open (the events of the
     * selected component, for one).
     */
    private static void whenSelected(
            ViewResourceEditor editor, String structurePath, Runnable then) {
        long deadline = System.currentTimeMillis() + 3_000;
        Timer poll = new Timer(100, null);
        poll.addActionListener(
                e -> {
                    boolean selected;
                    try {
                        selected =
                                editor.getAdapter()
                                        .getSelection()
                                        .getPaths()
                                        .contains(structurePath);
                    } catch (RuntimeException ex) {
                        selected = false;
                    }
                    if (selected || System.currentTimeMillis() > deadline) {
                        poll.stop();
                        then.run();
                    }
                });
        poll.start();
    }

    /** The view structure's path of a component by its name chain, root first. */
    static String componentPath(ViewStructure structure, List<String> names) {
        if (structure == null || structure.root == null || names.isEmpty()) {
            return null;
        }
        ComponentStructure at = structure.root;
        if (!names.get(0).equals(at.name)) {
            return null;
        }
        for (String name : names.subList(1, names.size())) {
            ComponentStructure next = null;
            if (at.children != null) {
                for (ComponentStructure child : at.children) {
                    if (name.equals(child.name)) {
                        next = child;
                        break;
                    }
                }
            }
            if (next == null) {
                break;
            }
            at = next;
        }
        return at.path;
    }

    /** The Configuration Explorer node for an element after {@code @}, or null. */
    private ConfigTreeTableNode configNode(ResourcePath path, ViewNodePath node) {
        Optional<ViewConfig> config =
                context.getProject()
                        .getResource(path)
                        .map(r -> ViewConfig.fromProjectResource(r, ViewWorkspace.GSON));
        if (config.isEmpty()) {
            return null;
        }
        List<ConfigTreeTableNode> all = new ArrayList<>();
        for (ConfigTreeTableNode top :
                new ConfigurationParser(DesignerHook.get(context))
                        .parseConfig(config.get(), null)) {
            flatten(top, all);
        }
        String owner = node.owner();
        String property = node.propertyLocation();
        List<ActionNode> actions = new ArrayList<>();
        for (ConfigTreeTableNode n : all) {
            String location = n.getLocation() == null ? null : n.getLocation().getPath();
            if (node.isBinding() && n instanceof BindingNode && property.equals(location)) {
                return n;
            }
            if (node.isChangeScript()
                    && n instanceof PropertyChangeNode
                    && property.equals(location)) {
                return n;
            }
            if (n instanceof MessageHandlerNode
                    && owner.equals(location)
                    && n.getUserObject() instanceof MessageHandlerConfig h
                    && h.messageType != null
                    && h.messageType.equals(node.messageHandler())) {
                return n;
            }
            if (n instanceof CustomMethodNode
                    && owner.equals(location)
                    && n.getUserObject() instanceof CustomMethodConfig m
                    && m.name != null
                    && m.name.equals(node.customMethod())) {
                return n;
            }
            if (node.extensionFunction() != null
                    && n instanceof ExtensionFunctionNode
                    && owner.equals(location)) {
                return n;
            }
            if (node.isEvent()
                    && n instanceof ActionNode action
                    && owner.equals(parentLocation(action))
                    && node.eventCategory().equals(field(action, "category"))
                    && node.eventName().equals(field(action, "event"))) {
                actions.add(action);
            }
        }
        if (!actions.isEmpty()) {
            int index = Math.max(0, node.eventActionIndex());
            return actions.get(Math.min(index, actions.size() - 1));
        }
        return null;
    }

    private static void flatten(ConfigTreeTableNode node, List<ConfigTreeTableNode> out) {
        out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            TreeTableNode child = node.getChildAt(i);
            if (child instanceof ConfigTreeTableNode c) {
                flatten(c, out);
            }
        }
    }

    private static String parentLocation(ActionNode action) {
        if (action.getParent() instanceof ConfigTreeTableNode parent
                && parent.getLocation() != null) {
            return parent.getLocation().getPath();
        }
        return null;
    }

    /** A private property of a Configuration Explorer node (Kotlin keeps them as fields). */
    private static String field(Object node, String name) {
        try {
            Field f = node.getClass().getDeclaredField(name);
            f.setAccessible(true);
            Object value = f.get(node);
            return value == null ? null : value.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Scrolls the Property Editor to the property and flashes its row. */
    private void revealProperty(ViewWorkspace workspace, ViewNodePath node) {
        try {
            PropertyEditorFrame frame = workspace.getPropertyEditor();
            PropertyType scope = PropertyType.valueOf(node.propertyScope());
            ComponentScopeEditor editor = frame.getEditorFor(scope);
            String inScope = node.propertyInScope();
            if (editor == null || inScope == null) {
                return;
            }
            Optional<NodeEditor> row = findEditor(editor, inScope);
            row.ifPresent(PerspectiveSupport::flash);
        } catch (RuntimeException | LinkageError e) {
            logger.debug("Could not show property {}", node.property(), e);
        }
    }

    private static Optional<NodeEditor> findEditor(JsonEditor editor, String path) {
        // Deepest first: a nested property may sit in a collapsed parent.
        String p = path;
        while (true) {
            try {
                Optional<NodeEditor> found = editor.findEditorFor(JsonPath.parse(p));
                if (found.isPresent()) {
                    return found;
                }
            } catch (RuntimeException ignored) {
                // not a parseable path; try its parent
            }
            int cut = Math.max(p.lastIndexOf('.'), p.lastIndexOf('['));
            if (cut <= 0) {
                return Optional.empty();
            }
            p = p.substring(0, cut);
        }
    }

    private static void flash(Component row) {
        if (!(row instanceof JComponent c)) {
            return;
        }
        Rectangle bounds = new Rectangle(0, 0, c.getWidth(), c.getHeight());
        c.scrollRectToVisible(bounds);
        Color before = c.getBackground();
        boolean opaque = c.isOpaque();
        Color highlight = UIManager.getColor("List.selectionBackground");
        if (highlight == null) {
            return;
        }
        c.setOpaque(true);
        c.setBackground(highlight);
        Timer restore =
                new Timer(
                        900,
                        e -> {
                            c.setBackground(before);
                            c.setOpaque(opaque);
                            c.repaint();
                        });
        restore.setRepeats(false);
        restore.start();
    }
}
