package com.jlshell.ui.swing;

import com.jlshell.terminal.model.GlassTransparency;
import com.jlshell.ui.theme.GlassStyle;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import javax.swing.*;

/**
 * Sample only the covered part of our own Swing window, once when the menu opens.
 * The final texture is opaque so Windows can keep its native popup and LCD text.
 */
public final class MenuGlass {
    static final String POPUP_STYLE = "jlshell.popup.glassStyle";
    private static final int SCALE = 4;
    private static boolean sampling;

    private MenuGlass() {}

    // Follow the invoker of a submenu as its own popup may already have a separate window.
    static boolean inPlugin(Component owner) {
        Component current = owner;
        for (int hops = 0; current != null && hops < 128; hops++) {
            if (current instanceof PluginPanel panel && panel.hasPluginContent()) return true;
            current = current instanceof JPopupMenu popup ? popup.getInvoker() : current.getParent();
        }
        return false;
    }

    public static boolean windowsPluginMenu(Component owner) {
        return com.formdev.flatlaf.util.SystemInfo.isWindows && inPlugin(owner);
    }

    public static boolean needsOpaquePopup(Component owner) {
        return owner instanceof JComponent c && WorkbenchGlass.active(WorkbenchGlass.ownerRoot(c));
    }

    public static void applyTextHints(Graphics2D g) {
        WindowsGlassText.applyHints(g);
    }

    public static TexturePaint backdrop(Component invoker, Rectangle screenBounds, int inset, Color tint) {
        if (!(invoker instanceof JComponent source) || tint == null || !SwingUtilities.isEventDispatchThread()
                || sampling || screenBounds.isEmpty() || screenBounds.width > 2048 || screenBounds.height > 3072
                || (long) screenBounds.width * screenBounds.height > 2_000_000) return null;
        int transparency = WorkbenchGlass.menuTransparency(source);
        if (transparency == 0) return null;
        JRootPane root = WorkbenchGlass.ownerRoot(source);
        if (root == null || !root.isShowing()) return null;
        sampling = true;
        try {
            Point origin = root.getLocationOnScreen();
            Rectangle area = new Rectangle(screenBounds);
            area.translate(-origin.x, -origin.y);
            if (!area.intersects(0, 0, root.getWidth(), root.getHeight())) return null;
            int radius = switch (WorkbenchGlass.strength(source)) {
                case GlassStyle.SOFT -> 3;
                case GlassStyle.STRONG -> 11;
                default -> 7;
            };
            int pad = (radius + 1) * SCALE;
            area.grow(pad, pad);
            int width = Math.ceilDiv(area.width, SCALE), height = Math.ceilDiv(area.height, SCALE);
            var sample = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D g = sample.createGraphics();
            try {
                // Areas outside the owner fade into the menu's own color.
                g.setColor(new Color(tint.getRGB()));
                g.fillRect(0, 0, width, height);
                g.scale(1.0 / SCALE, 1.0 / SCALE);
                g.translate(-area.x, -area.y);
                g.setClip(area.intersection(new Rectangle(root.getSize())));
                root.printAll(g);
                // Src-painted glass has no desktop behind it in a Swing print.
                // Back only those translucent pixels with a diffuse, theme-aware tone.
                g.setTransform(new java.awt.geom.AffineTransform());
                g.setClip(null);
                g.setComposite(AlphaComposite.DstOver);
                g.setColor(new Color(tint.getGreen() < 128 ? 0x33353a : 0xa3b1c9));
                g.fillRect(0, 0, width, height);
            } finally {
                g.dispose();
            }
            var image = tint(blur(sample, radius), radius, tint, transparency);
            return new TexturePaint(image, new Rectangle(inset - SCALE, inset - SCALE,
                    image.getWidth() * SCALE, image.getHeight() * SCALE));
        } catch (RuntimeException failure) {
            // A disappearing owner or a plugin which cannot print must not block menu actions.
            return null;
        } finally {
            sampling = false;
        }
    }

    private static BufferedImage blur(BufferedImage image, int radius) {
        int size = radius * 2 + 1;
        float[] weights = new float[size];
        // A separable tent filter avoids sharp echoes around bright text and dividers.
        float total = (radius + 1) * (radius + 1);
        for (int i = 0; i < size; i++) weights[i] = (radius + 1 - Math.abs(i - radius)) / total;
        var horizontal = new ConvolveOp(new Kernel(size, 1, weights), ConvolveOp.EDGE_NO_OP, null);
        var vertical = new ConvolveOp(new Kernel(1, size, weights), ConvolveOp.EDGE_NO_OP, null);
        return vertical.filter(horizontal.filter(image, null), image);
    }

    // Popups sit over an already tinted surface. Give the midrange more room
    // to show that surface without changing zero or the slider's upper limit.
    static float mix(int transparency) {
        double level = GlassTransparency.effectivePercent(transparency, GlassStyle.MAX_MENU);
        return (float) (level * (2 - level / GlassStyle.MAX_MENU) / 100);
    }

    // A right click within a floating panel should inherit its menu settings
    // without activating native window transparency on that panel.
    public static void inheritStyle(JRootPane popup, Component invoker) {
        if (popup == null) return;
        var owner = invoker instanceof JComponent source ? WorkbenchGlass.ownerRoot(source) : null;
        popup.putClientProperty(POPUP_STYLE, owner == null ? null : WorkbenchGlass.style(owner));
    }

    static boolean hasBackdrop(JComponent component) {
        JRootPane root = component == null ? null : component.getRootPane();
        return root != null && root.getClientProperty(POPUP_STYLE) instanceof GlassStyle;
    }

    private static BufferedImage tint(BufferedImage blurred, int radius, Color base, int transparency) {
        // Drop the unfiltered kernel margins, retaining one blurred pixel for interpolation.
        int width = blurred.getWidth() - 2 * radius, height = blurred.getHeight() - 2 * radius;
        int[] rgb = blurred.getRGB(radius, radius, width, height, null, 0, width);
        int red = base.getRed(), green = base.getGreen(), blue = base.getBlue();
        float mix = mix(transparency);
        for (int i = 0; i < rgb.length; i++) {
            int dr = (rgb[i] >> 16 & 255) - red;
            int dg = (rgb[i] >> 8 & 255) - green;
            int db = (rgb[i] & 255) - blue;
            // Use the requested transparency for similar tones. Taper it when an opposite
            // theme (e.g. a white document under a dark menu) would wash out the labels.
            float lumaDelta = .2126f * dr + .7152f * dg + .0722f * db;
            float excess = Math.max(0, (green < 128 ? lumaDelta : -lumaDelta) - 28);
            float amount = mix / (1 + mix * excess / 38);
            rgb[i] = Math.round(red + amount * dr) << 16 | Math.round(green + amount * dg) << 8
                    | Math.round(blue + amount * db);
        }
        var result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        result.setRGB(0, 0, width, height, rgb, 0, width);
        // Keep a subtle change of tone on a uniform desktop and where the menu
        // extends past its owner. Bake it into the sample once, never per hover.
        if (Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue)) <= 24) {
            Graphics2D g = result.createGraphics();
            try {
                int alpha = Math.min(14, Math.round(transparency * .5f));
                Color top = green < 128 ? new Color(195, 197, 203, alpha) : new Color(255, 255, 255, alpha * 2);
                Color bottom = green < 128 ? new Color(25, 26, 29, alpha) : new Color(255, 255, 255, 0);
                g.setPaint(new GradientPaint(0, 0, top, 0, height, bottom));
                g.fillRect(0, 0, width, height);
            } finally {
                g.dispose();
            }
        }
        return result;
    }
}
