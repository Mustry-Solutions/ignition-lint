package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.designer.model.DesignerContext;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.designer.nav.Navigator;
import dev.bwdesigngroup.lint.designer.ui.ProblemActions;
import dev.bwdesigngroup.lint.designer.ui.RuleDocs;
import java.util.List;
import javax.swing.SwingUtilities;

/** The Problems panel's and the editors' actions, done by the navigator and the fixer. */
public final class LintActions implements ProblemActions {
    private final DesignerContext context;
    private final LintClient client;
    private final Navigator navigator;
    private final Fixer fixer;

    public LintActions(
            DesignerContext context, LintClient client, Navigator navigator, Fixer fixer) {
        this.context = context;
        this.client = client;
        this.navigator = navigator;
        this.fixer = fixer;
    }

    @Override
    public void goTo(Finding finding) {
        navigator.goTo(finding);
    }

    @Override
    public void fix(Finding finding) {
        fixer.fix(finding);
    }

    @Override
    public void fixAll(List<Finding> findings) {
        fixer.fixAll(findings);
    }

    @Override
    public boolean canSuppress(Finding finding) {
        return fixer.canSuppress(finding);
    }

    @Override
    public void suppress(Finding finding) {
        fixer.suppress(finding);
    }

    @Override
    public void showRule(Finding finding) {
        client.ruleDocs(finding.code())
                .thenAccept(
                        docs ->
                                SwingUtilities.invokeLater(
                                        () ->
                                                RuleDocs.show(
                                                        context.getFrame(),
                                                        finding.code() + " " + finding.name(),
                                                        docs == null ? finding.message() : docs)));
    }
}
