package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.IgnitionDesigner;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.model.ResourceWorkspace;
import com.inductiveautomation.ignition.designer.tabbedworkspace.ResourceEditor;
import com.inductiveautomation.ignition.designer.tabbedworkspace.TabbedResourceWorkspace;
import dev.bwdesigngroup.lint.common.ResourceFile;
import dev.bwdesigngroup.lint.designer.ui.ProblemsFrame;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.Timer;

/**
 * The resource in the selected editor of the selected workspace, for the Problems panel's Current
 * scope. Workspaces do not announce tab changes in one way, so it is checked a few times a second.
 */
public final class CurrentEditor implements ProblemsFrame.CurrentResource {
    private final DesignerContext context;
    private final ProjectFiles files;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final Timer timer;
    private ResourcePath current;

    public CurrentEditor(DesignerContext context, ProjectFiles files) {
        this.context = context;
        this.files = files;
        this.timer = new Timer(400, e -> check());
    }

    public void start() {
        timer.start();
    }

    public void stop() {
        timer.stop();
    }

    /** The resource being edited, or null. */
    public ResourcePath path() {
        return current;
    }

    private void check() {
        ResourcePath now = selected();
        if (!Objects.equals(now, current)) {
            current = now;
            listeners.forEach(Runnable::run);
        }
    }

    private ResourcePath selected() {
        if (!(context.getFrame() instanceof IgnitionDesigner designer)
                || designer.getWorkspace() == null) {
            return null;
        }
        ResourceWorkspace ws = designer.getWorkspace().getSelectedWorkspace();
        if (ws instanceof TabbedResourceWorkspace tabbed) {
            ResourceEditor<?> editor = tabbed.getSelectedEditor();
            return editor == null ? null : editor.getResourcePath();
        }
        return null;
    }

    @Override
    public Set<String> files() {
        Set<String> out = new HashSet<>();
        if (current != null) {
            for (ResourceFile f : files.files(current)) {
                out.add(f.projectPath());
            }
        }
        return out;
    }

    @Override
    public String name() {
        if (current == null) {
            return null;
        }
        String folder = current.getFolderPath();
        if ("script-python".equals(current.getType())) {
            return folder.replace('/', '.');
        }
        return folder == null || folder.isEmpty() ? current.getType() : current.getName();
    }

    @Override
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }
}
