package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.common.licensing.LicenseState;
import com.inductiveautomation.ignition.designer.IgnitionDesigner;
import com.inductiveautomation.ignition.designer.model.AbstractDesignerModuleHook;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.model.ResourceWorkspace;
import com.jidesoft.docking.DockableFrame;
import com.jidesoft.docking.DockingManager;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.designer.browser.BrowserBadges;
import dev.bwdesigngroup.lint.designer.editor.DialogScripts;
import dev.bwdesigngroup.lint.designer.editor.ScriptEditors;
import dev.bwdesigngroup.lint.designer.nav.Navigator;
import dev.bwdesigngroup.lint.designer.ui.ProblemsFrame;
import dev.bwdesigngroup.lint.designer.ui.StatusIndicator;
import java.util.List;
import java.util.Objects;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Designer hook: the Problems panel, the status bar counts, marks in script editors and the Project
 * Browser, and the go-to and fix actions, all fed by one {@link LintClient}.
 */
public class IgnitionLintDesignerHook extends AbstractDesignerModuleHook {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Hook");

    private DesignerContext context;
    private LintClient client;
    private ScriptEditors editors;
    private DialogScripts dialogs;
    private DesignerSync sync;
    private Fixer fixer;
    private CurrentEditor current;
    private BrowserBadges badges;
    private PerspectiveBridge perspective;
    private ProblemsFrame problems;
    private StatusIndicator status;
    private Timer follow;
    private String lastWorkspace;
    private boolean problemsOpen;

    @Override
    public void startup(DesignerContext context, LicenseState activationState) throws Exception {
        super.startup(context, activationState);
        this.context = context;
        I18n.register();
        client =
                new LintClient(
                        context.getProjectName(), new RpcGateway83(), SwingUtilities::invokeLater);
        ProjectFiles files = new ProjectFiles(context);
        perspective = PerspectiveBridge.create(context);
        editors = new ScriptEditors(context, client, files, () -> sync.request());
        sync = new DesignerSync(context, client, files, editors);
        fixer = new Fixer(context, client, files, editors, perspective, () -> sync.request());
        Navigator navigator = new Navigator(context, files, editors, perspective);
        LintActions actions = new LintActions(context, client, navigator, fixer);
        editors.setActions(actions);
        current = new CurrentEditor(context, files);
        dialogs = new DialogScripts(context, client, editors, current::path);
        problems = new ProblemsFrame(client, current, actions);
        status = new StatusIndicator(client, this::showProblems);
        badges = new BrowserBadges(context, client);

        client.start();
        // The workspaces, the Project Browser and the status bar are complete once the Designer
        // frame has finished starting the modules.
        SwingUtilities.invokeLater(
                () -> {
                    editors.start();
                    dialogs.start();
                    sync.start();
                    current.start();
                    badges.start();
                    if (perspective != null) {
                        perspective.startIdleCommits();
                    }
                    try {
                        context.getStatusBar().addDisplay(status);
                    } catch (RuntimeException e) {
                        logger.debug("No status bar for the lint counts", e);
                    }
                    follow = new Timer(400, e -> followWorkspaces());
                    follow.start();
                });
        logger.info("Ignition Lint started for project {}", context.getProjectName());
    }

    @Override
    public void shutdown() {
        if (context == null) {
            return;
        }
        try {
            context.getStatusBar().removeDisplay(status);
        } catch (RuntimeException e) {
            // the Designer is closing
        }
        if (follow != null) {
            follow.stop();
        }
        if (perspective != null) {
            perspective.stop();
        }
        badges.stop();
        current.stop();
        sync.stop();
        dialogs.stop();
        editors.stop();
        fixer.stop();
        client.stop();
        logger.info("Ignition Lint stopped");
    }

    @Override
    public void notifyProjectSaveDone() {
        super.notifyProjectSaveDone();
        // The Designer calls this off the EDT; the client and the sync live on it.
        SwingUtilities.invokeLater(
                () -> {
                    if (client != null) {
                        client.projectSaved();
                        sync.request();
                    }
                });
    }

    @Override
    public List<DockableFrame> getFrames() {
        return problems == null ? List.of() : List.of(problems);
    }

    /**
     * The Designer keeps a panel layout per workspace. The Problems panel stays with the user: when
     * it was open in the workspace they leave (often through Go to), it opens in the next one.
     */
    private void followWorkspaces() {
        DockingManager dm = context.getDockingManager();
        DockableFrame frame = dm == null ? null : dm.getFrame(ProblemsFrame.KEY);
        if (frame == null || !(context.getFrame() instanceof IgnitionDesigner designer)) {
            return;
        }
        ResourceWorkspace ws = designer.getWorkspace().getSelectedWorkspace();
        String key = ws == null ? null : ws.getKey();
        if (!Objects.equals(key, lastWorkspace)) {
            lastWorkspace = key;
            if (problemsOpen && frame.isHidden()) {
                dm.showFrame(ProblemsFrame.KEY);
            }
            return;
        }
        problemsOpen = !frame.isHidden();
    }

    private void showProblems() {
        try {
            DockingManager dm = context.getDockingManager();
            dm.showFrame(ProblemsFrame.KEY);
            dm.activateFrame(ProblemsFrame.KEY);
        } catch (RuntimeException e) {
            logger.warn("Could not show the Problems panel", e);
        }
    }
}
