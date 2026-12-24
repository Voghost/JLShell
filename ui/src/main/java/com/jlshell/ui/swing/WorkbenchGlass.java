package com.jlshell.ui.swing;

import com.jlshell.terminal.model.GlassTransparency;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.theme.GlassStyle;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Component;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import javax.swing.JRootPane;

/** Workbench surfaces share the native material, but not the terminal's foreground or tint. */
final class WorkbenchGlass {
    static final String STYLE = "jlshell.workbench.glassStyle";
    private static final GlassStyle PLAIN = new GlassStyle(0, 0, GlassStyle.STANDARD);

    private WorkbenchGlass() {}

    static void setTransparency(JRootPane root, int percent) {
        GlassStyle current = style(root);
        setStyle(root, new GlassStyle(percent, current.menuTransparency(), current.strength()));
    }

    static void setStyle(JRootPane root, GlassStyle style) {
        if (style.equals(root.getClientProperty(STYLE))) return;
        root.putClientProperty(STYLE, style);
        root.repaint();
    }

    static GlassStyle style(JRootPane root) {
        if (root == null) return PLAIN;
        if (root.getClientProperty(MenuGlass.POPUP_STYLE) instanceof GlassStyle popup) return popup;
        return root.getClientProperty(STYLE) instanceof GlassStyle value ? value : PLAIN;
    }

    // A heavyweight submenu has a different window. Follow the invoker back to
    // the original window so that settings previews stay local to their dialog.
    static JRootPane ownerRoot(JComponent invoker) {
        Component current = invoker;
        for (int hops = 0; current != null && hops < 128; hops++) {
            if (current instanceof JRootPane root) return root;
            current = current instanceof JPopupMenu menu && menu.getInvoker() != null
                    ? menu.getInvoker() : current.getParent();
        }
        return null;
    }

    static int strength(JComponent component) {
        return style(ownerRoot(component)).strength();
    }

    static boolean active(JRootPane root) {
        return root != null && Boolean.TRUE.equals(root.getClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE));
    }

    static int menuTransparency(JComponent invoker) {
        JRootPane root = ownerRoot(invoker);
        return active(root) || MenuGlass.hasBackdrop(root) ? style(root).menuTransparency() : 0;
    }

    static int transparency(JComponent component) {
        JRootPane root = component.getRootPane();
        return active(root) ? style(root).chromeTransparency() : 0;
    }

    static Color surface(Color base, double transparency) {
        return surface(base, transparency, 1);
    }

    // Scale before applying each layer's weight so title, frame and sidebar keep
    // their relative contrast even when the slider approaches its upper limit.
    static Color surface(Color base, double transparency, double weight) {
        if (transparency <= 0) return base;
        // The dark palette already separates the frame, panels and editor. Vary
        // only alpha so that enabling glass doesn't turn charcoal into navy.
        if (base.getGreen() < 128) {
            return tint(base, GlassTransparency.darkSurfacePercent(transparency, GlassStyle.MAX_CHROME) * weight);
        }
        double transmission = GlassTransparency.effectivePercent(transparency, GlassStyle.MAX_CHROME) * weight;
        double amount = Math.min(1, transparency * weight / 20);
        int r = base.getRed(), g = base.getGreen(), b = base.getBlue();
        return tint(new Color(
                (int) Math.round(r + amount * (255 - r) * .55),
                (int) Math.round(g + amount * (255 - g) * .61),
                (int) Math.round(b + amount * (255 - b) * .86)), transmission);
    }

    static Color tint(Color color, double transparency) {
        if (transparency == 0) return color;
        int alpha = (int) Math.round(255 * (1 - transparency / 100));
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha);
    }

    static Map<String, Color> secondaryAction(Color foreground) {
        return Map.of(
                "background", tint(foreground, 91),
                "hoverBackground", tint(foreground, 84),
                "pressedBackground", tint(foreground, 79),
                "borderColor", tint(foreground, 78),
                "disabledBackground", tint(foreground, 95),
                "disabledBorderColor", tint(foreground, 87));
    }

    static void paintFrame(JComponent target, Graphics graphics, boolean titleBar) {
        paintFrame(target, graphics, titleBar, transparency(target));
    }

    // The opaque bars cover the edges of the Windows material at fractional DPI.
    static void paintSolidBar(JComponent target, Graphics graphics, boolean titleBar) {
        paintFrame(target, graphics, titleBar, 0);
    }

    private static void paintFrame(JComponent target, Graphics graphics, boolean titleBar, int percent) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            // Replace, never blend over an earlier pass. Otherwise the title bar and
            // overlapping containers become opaque again on partial repaints.
            if (percent > 0) g.setComposite(AlphaComposite.Src);
            Color frame = surface(SwingTheme.color("frame"), percent);
            if (titleBar) {
                g.setPaint(new GradientPaint(0, 0, surface(SwingTheme.color("headerTint"), percent, .85),
                        Math.max(400, target.getWidth() * .55f), 0, frame));
            } else g.setColor(frame);
            g.fillRect(0, 0, target.getWidth(), target.getHeight());
        } finally { g.dispose(); }
    }
}
