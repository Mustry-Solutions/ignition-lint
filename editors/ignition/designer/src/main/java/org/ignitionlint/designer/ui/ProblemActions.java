package org.ignitionlint.designer.ui;

import java.util.List;
import org.ignitionlint.common.model.Finding;

/** What the Problems list can do with findings; the Designer hook wires the implementations. */
public interface ProblemActions {
    /** Opens the finding's resource at the finding. */
    void goTo(Finding finding);

    /** Applies the finding's fix to the resource as an unsaved change. */
    void fix(Finding finding);

    /** Applies every safe fix of the files of these findings. */
    void fixAll(List<Finding> findings);

    /** Whether a suppression comment can be added for the finding (script findings). */
    boolean canSuppress(Finding finding);

    /** Adds a suppression comment for the finding's code to its line. */
    void suppress(Finding finding);

    /** Shows the rule's documentation. */
    void showRule(Finding finding);
}
