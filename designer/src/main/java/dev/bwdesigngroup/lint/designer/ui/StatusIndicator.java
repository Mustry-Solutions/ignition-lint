package dev.bwdesigngroup.lint.designer.ui;

import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.Counts;
import dev.bwdesigngroup.lint.designer.I18n;
import dev.bwdesigngroup.lint.designer.LintClient;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * Error and warning counts of the project in the Designer's status bar. A click shows the Problems
 * panel.
 */
public final class StatusIndicator extends JPanel {
    private final LintClient client;
    private final JLabel errors = new JLabel();
    private final JLabel warnings = new JLabel();

    public StatusIndicator(LintClient client, Runnable onClick) {
        super(new FlowLayout(FlowLayout.LEFT, 6, 0));
        this.client = client;
        setOpaque(false);
        setName("IgnitionLint.Status");
        setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
        errors.setIcon(Icons.severity(Severity.ERROR));
        warnings.setIcon(Icons.severity(Severity.WARNING));
        add(errors);
        add(warnings);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        MouseAdapter click =
                new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        onClick.run();
                    }
                };
        addMouseListener(click);
        errors.addMouseListener(click);
        warnings.addMouseListener(click);
        client.addListener(this::refresh);
        refresh();
    }

    private void refresh() {
        String tip;
        if (client.status() != null && !client.status().available()) {
            errors.setText(I18n.get("status.unavailable"));
            errors.setIcon(Icons.severity(Severity.INFO));
            warnings.setVisible(false);
            tip = client.status().reason();
        } else {
            Counts counts = client.counts();
            errors.setIcon(Icons.severity(Severity.ERROR));
            errors.setText(Integer.toString(counts.errors()));
            warnings.setText(Integer.toString(counts.warnings()));
            warnings.setVisible(true);
            tip =
                    client.isBusy()
                            ? I18n.get("status.busy")
                            : I18n.get(
                                    "status.tooltip",
                                    counts.errors(),
                                    counts.warnings(),
                                    counts.infos(),
                                    client.project());
        }
        setToolTipText(tip);
        errors.setToolTipText(tip);
        warnings.setToolTipText(tip);
    }
}
