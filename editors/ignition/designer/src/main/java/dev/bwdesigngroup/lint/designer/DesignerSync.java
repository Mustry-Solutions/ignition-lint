package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.common.resourcecollection.ChangeOperation;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceFilter;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.project.DesignerProjectResourceListener;
import dev.bwdesigngroup.lint.designer.editor.ScriptEditors;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.Timer;

/**
 * Keeps the client's unsaved texts current: after any change to the Designer's project (editors
 * commit, fixes, renames, deletes) and after a pause in typing, the unsaved texts are gathered and
 * handed to {@link LintClient#sync}, which lints what changed.
 */
public final class DesignerSync {
    private static final int QUIET_MS = 250;

    private final DesignerContext context;
    private final LintClient client;
    private final ProjectFiles files;
    private final ScriptEditors editors;
    private final Timer timer;
    private final DesignerProjectResourceListener listener =
            new DesignerProjectResourceListener() {
                @Override
                public void resourcesCreated(
                        String project, List<ChangeOperation.CreateResourceOperation> ops) {
                    request();
                }

                @Override
                public void resourcesModified(
                        String project, List<ChangeOperation.ModifyResourceOperation> ops) {
                    request();
                }

                @Override
                public void resourcesDeleted(
                        String project, List<ChangeOperation.DeleteResourceOperation> ops) {
                    request();
                }

                @Override
                public ResourceFilter getResourceFilter() {
                    return ResourceFilter.ALL_RESOURCES;
                }
            };

    public DesignerSync(
            DesignerContext context, LintClient client, ProjectFiles files, ScriptEditors editors) {
        this.context = context;
        this.client = client;
        this.files = files;
        this.editors = editors;
        this.timer = new Timer(QUIET_MS, e -> run());
        this.timer.setRepeats(false);
    }

    public void start() {
        context.getProject().addResourceListener(listener);
        request();
    }

    public void stop() {
        timer.stop();
        context.getProject().removeResourceListener(listener);
    }

    /** Gathers and syncs shortly, coalescing bursts of changes. Any thread. */
    public void request() {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            timer.restart();
        } else {
            javax.swing.SwingUtilities.invokeLater(timer::restart);
        }
    }

    private void run() {
        ProjectFiles.Unsaved unsaved = files.unsaved();
        Map<String, String> texts = new HashMap<>(unsaved.texts());
        texts.putAll(editors.liveTexts());
        client.sync(texts, unsaved::isDeleted);
    }
}
