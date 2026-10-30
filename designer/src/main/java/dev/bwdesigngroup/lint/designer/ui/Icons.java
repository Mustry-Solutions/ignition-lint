package dev.bwdesigngroup.lint.designer.ui;

import com.inductiveautomation.ignition.client.icons.VectorIcon;
import com.inductiveautomation.ignition.client.icons.VectorIcons;
import dev.bwdesigngroup.lint.common.model.Severity;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import javax.swing.Icon;

/** The Designer's own vector icons, with a small painted fallback when a name is missing. */
public final class Icons {
    public static final Color ERROR = new Color(0xD3, 0x3A, 0x3A);
    public static final Color WARNING = new Color(0xE0, 0x9A, 0x1F);
    public static final Color INFO = new Color(0x2F, 0x7C, 0xE0);
    public static final Color MUTED = new Color(0x8A, 0x8A, 0x8A);

    private Icons() {}

    public static Color color(Severity severity) {
        return switch (severity) {
            case ERROR -> ERROR;
            case WARNING -> WARNING;
            default -> INFO;
        };
    }

    public static Icon severity(Severity severity) {
        String name =
                switch (severity) {
                    case ERROR -> "error";
                    case WARNING -> "warning";
                    default -> "info";
                };
        return vector(name, color(severity), new Dot(color(severity)));
    }

    /** The severity icon at 12 px, for Project Browser badges. */
    public static VectorIcon badge(Severity severity) {
        VectorIcon icon =
                vectorOrNull(severity == Severity.ERROR ? "error" : "warning", color(severity));
        return icon == null ? null : icon.scaleToSize(12);
    }

    public static Icon goTo() {
        return vector("arrow-right", MUTED, new Dot(MUTED));
    }

    public static Icon goToHover() {
        return vector("arrow-right", INFO, new Dot(INFO));
    }

    public static Icon fix() {
        return vector("lightbulb", MUTED, new Dot(MUTED));
    }

    public static Icon fixHover() {
        return vector("lightbulb", WARNING, new Dot(WARNING));
    }

    public static Icon refresh() {
        return vector("refresh", null, new Dot(MUTED));
    }

    public static Icon panel() {
        return vector("warning", null, new Dot(WARNING));
    }

    private static Icon vector(String name, Color color, Icon fallback) {
        VectorIcon icon = vectorOrNull(name, color);
        return icon == null ? fallback : icon;
    }

    private static VectorIcon vectorOrNull(String name, Color color) {
        try {
            return color == null ? VectorIcons.get(name) : VectorIcons.get(name, color);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A 16 px filled dot, when the platform has no icon of that name. */
    private record Dot(Color color) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.setStroke(new BasicStroke(1.5f));
            g2.fillOval(x + 4, y + 4, 8, 8);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }
}
