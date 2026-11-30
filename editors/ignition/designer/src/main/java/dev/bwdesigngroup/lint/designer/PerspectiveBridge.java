package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import org.slf4j.LoggerFactory;

/**
 * What the module does with Perspective's own editors. The implementation is the only code that
 * names Perspective classes and is created by reflection, so a Designer without Perspective never
 * loads it.
 */
public interface PerspectiveBridge {
    String MODULE_ID = "com.inductiveautomation.perspective";
    String IMPLEMENTATION = "dev.bwdesigngroup.lint.designer.perspective.PerspectiveSupport";

    /** Opens a view at the element a node path names. Runs on the EDT. */
    void goToView(ResourcePath view, String nodePath);

    /** Opens another Perspective resource (style class, page configuration). Runs on the EDT. */
    void locate(ResourcePath path);

    /** Whether the path is a Perspective view. */
    boolean isView(ResourcePath path);

    /**
     * Commits the open editor of a view so the project holds what it shows. Blocks while the view
     * serializes; call off the EDT.
     */
    void commitIfOpen(ResourcePath view);

    /** Commits the selected view shortly after the user pauses editing it. */
    void startIdleCommits();

    void stop();

    /** The bridge, or null when Perspective is not installed in this Designer. */
    static PerspectiveBridge create(DesignerContext context) {
        if (context.getModule(MODULE_ID) == null) {
            return null;
        }
        try {
            return (PerspectiveBridge)
                    Class.forName(IMPLEMENTATION)
                            .getConstructor(DesignerContext.class)
                            .newInstance(context);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer")
                    .warn("Perspective editors are not available to Ignition Lint", e);
            return null;
        }
    }
}
