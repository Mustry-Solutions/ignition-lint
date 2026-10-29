package dev.bwdesigngroup.lint.designer.ui;

import com.inductiveautomation.ignition.client.icons.VectorIcons;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JTextField;

/** A text field with a search icon and a grey hint while empty, like the Project Browser's. */
final class FilterField extends JTextField {
    private final String hint;
    private final Icon icon;

    FilterField(String hint, int columns) {
        super(columns);
        this.hint = hint;
        Icon i;
        try {
            i = VectorIcons.get("search", Icons.MUTED);
        } catch (RuntimeException e) {
            i = null;
        }
        this.icon = i;
        int left = icon == null ? 4 : icon.getIconWidth() + 8;
        setBorder(
                BorderFactory.createCompoundBorder(
                        getBorder(), BorderFactory.createEmptyBorder(0, left, 0, 2)));
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Insets insets = getInsets();
            if (icon != null) {
                icon.paintIcon(
                        this,
                        g2,
                        insets.left - icon.getIconWidth() - 4,
                        (getHeight() - icon.getIconHeight()) / 2);
            }
            if (getText().isEmpty() && !hasFocus()) {
                g2.setRenderingHint(
                        RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setColor(Icons.MUTED);
                g2.setFont(getFont());
                int y =
                        (getHeight() - g2.getFontMetrics().getHeight()) / 2
                                + g2.getFontMetrics().getAscent();
                g2.drawString(hint, insets.left, y);
            }
        } finally {
            g2.dispose();
        }
    }
}
