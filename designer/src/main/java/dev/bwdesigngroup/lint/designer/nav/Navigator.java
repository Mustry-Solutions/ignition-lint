package dev.bwdesigngroup.lint.designer.nav;

import com.inductiveautomation.ignition.common.resourcecollection.ResourceId;
import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceType;
import com.inductiveautomation.ignition.common.tags.config.model.TagReferenceLocation;
import com.inductiveautomation.ignition.designer.IgnitionDesigner;
import com.inductiveautomation.ignition.designer.WorkspaceManager;
import com.inductiveautomation.ignition.designer.location.Location;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.model.ResourceWorkspace;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractNavTreeNode;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractResourceNavTreeNode;
import com.inductiveautomation.ignition.designer.scripteditor.GatewayEventScriptType;
import com.inductiveautomation.ignition.designer.scripteditor.workspace.ScriptWorkspace;
import com.inductiveautomation.ignition.designer.tabbedworkspace.TabbedResourceWorkspace;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.common.ResourceFile;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.designer.PerspectiveBridge;
import dev.bwdesigngroup.lint.designer.ProjectFiles;
import dev.bwdesigngroup.lint.designer.editor.ScriptEditors;
import javax.swing.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens the resource of a finding at the finding, with the editor the Designer uses for it: scripts
 * in the Scripting workspace with the range selected, views through {@link PerspectiveNavigation},
 * anything else through its workspace or its Project Browser node.
 */
public final class Navigator {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Navigator");
    private static final ResourceType LIBRARY = new ResourceType("ignition", "script-python");

    private final DesignerContext context;
    private final ProjectFiles files;
    private final ScriptEditors editors;
    private final PerspectiveBridge perspective;

    /**
     * @param perspective null when Perspective is not installed
     */
    public Navigator(
            DesignerContext context,
            ProjectFiles files,
            ScriptEditors editors,
            PerspectiveBridge perspective) {
        this.context = context;
        this.files = files;
        this.editors = editors;
        this.perspective = perspective;
    }

    /** Opens the finding's resource and shows the finding in it; must run on the EDT. */
    public void goTo(Finding finding) {
        ResourcePath path = ProjectFiles.resourcePath(finding);
        if (path == null) {
            return;
        }
        try {
            ResourceType type = path.getResourceType();
            if (LIBRARY.equals(type) || GatewayEventScriptType.BY_RESOURCE_TYPE.containsKey(type)) {
                openScript(path, finding);
                return;
            }
            if (perspective != null && PerspectiveBridge.MODULE_ID.equals(path.getModuleId())) {
                if (perspective.isView(path)) {
                    perspective.goToView(path, finding.nodePath());
                } else {
                    perspective.locate(path);
                }
                return;
            }
            if (!openInWorkspace(path)) {
                openFromBrowser(path);
            }
        } catch (RuntimeException | LinkageError e) {
            logger.warn("Could not go to {}", finding.file(), e);
            openFromBrowser(path);
        }
    }

    private void openScript(ResourcePath path, Finding finding) {
        ScriptWorkspace workspace = editors.workspace();
        if (workspace == null) {
            openFromBrowser(path);
            return;
        }
        if (GatewayEventScriptType.BY_RESOURCE_TYPE.containsKey(path.getResourceType())) {
            workspace.showEventScripts();
        }
        workspace.locate(location(path));
        ResourceFile file = files.file(path, finding.dataKey());
        selectWhenOpen(file, finding, 0);
    }

    /** The editor attaches shortly after it opens; select once it has. */
    private void selectWhenOpen(ResourceFile file, Finding finding, int attempt) {
        Timer t =
                new Timer(
                        attempt == 0 ? 50 : 150,
                        e -> {
                            if (!editors.select(file, finding) && attempt < 20) {
                                selectWhenOpen(file, finding, attempt + 1);
                            }
                        });
        t.setRepeats(false);
        t.start();
    }

    private Location location(ResourcePath path) {
        return new Location(
                TagReferenceLocation.builder(new ResourceId(context.getProjectName(), path))
                        .build());
    }

    /** Opens a resource in the tabbed workspace that edits its type. */
    private boolean openInWorkspace(ResourcePath path) {
        if (!(context.getFrame() instanceof IgnitionDesigner designer)) {
            return false;
        }
        WorkspaceManager manager = designer.getWorkspace();
        for (int i = 0; i < manager.getWorkspaceCount(); i++) {
            ResourceWorkspace ws = manager.getWorkspace(i);
            if (ws instanceof TabbedResourceWorkspace tabbed
                    && tabbed.getDescriptor() != null
                    && path.getResourceType().equals(tabbed.getDescriptor().getResourceType())) {
                tabbed.locate(location(path));
                return true;
            }
        }
        return false;
    }

    /** Selects the resource's Project Browser node and opens it as a double-click would. */
    private void openFromBrowser(ResourcePath path) {
        AbstractNavTreeNode node = find(context.getProjectBrowserRoot(), path, 0);
        if (node != null) {
            node.expandAndSelect();
            node.onDoubleClick();
        }
    }

    private static AbstractNavTreeNode find(
            AbstractNavTreeNode node, ResourcePath path, int depth) {
        if (node == null || depth > 64) {
            return null;
        }
        if (node instanceof AbstractResourceNavTreeNode r && path.equals(r.getResourcePath())) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AbstractNavTreeNode found = find(node.getChildAt(i), path, depth + 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
