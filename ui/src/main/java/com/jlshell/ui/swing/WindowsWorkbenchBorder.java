package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.HiDPIUtils;
import com.formdev.flatlaf.util.SystemInfo;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;

/** A layered Windows peer has no system frame. Keep its outline above the caption buttons and content. */
final class WindowsWorkbenchBorder extends JComponent {
    static void install(JFrame frame) {
        if (!SystemInfo.isWindows_10_orLater || frame.isOpaque() || !frame.isUndecorated()) return;
        var root = frame.getRootPane();
        var outline = new WindowsWorkbenchBorder();
        root.setGlassPane(outline);
        outline.setVisible(true);
    }

    WindowsWorkbenchBorder() {
        setOpaque(false);
        setFocusable(false);
    }

    @Override public boolean contains(int x, int y) { return false; }

    // A dialog has no status bar. Blend into the opaque margin where the
    // rectangular acrylic layer stops, so the desktop can't show through.
    static void paintDialogMargins(Graphics graphics, int width, int height) {
        int radius = WindowsWindowCorners.RADIUS;
        int bottom = height - radius;
        var g = (Graphics2D) graphics.create();
        try {
            Color frame = SwingTheme.color("frame");
            g.setColor(frame);
            g.fillRect(0, bottom, width, radius);
            g.fillRect(0, 0, 1, height);
            g.fillRect(width - 1, 0, 1, height);
            g.setPaint(new GradientPaint(0, bottom - 2 * radius, new Color(frame.getRGB() & 0xffffff, true),
                    0, bottom, frame));
            g.fillRect(0, bottom - 2 * radius, width, 2 * radius);
        } finally { g.dispose(); }
    }

    @Override protected void paintComponent(Graphics graphics) {
        if (SwingUtilities.getWindowAncestor(this) instanceof JFrame frame) {
            paintOutline(graphics, getWidth(), getHeight(), frame.getExtendedState(),
                    frame.getGraphicsConfiguration().getDevice().getFullScreenWindow() == frame);
        }
    }

    static void paintOutline(Graphics graphics, int width, int height, int state, boolean fullScreen) {
        var shape = WindowsWindowCorners.outline(width, height, state, fullScreen);
        if (shape == null) return;
        var clip = graphics.getClipBounds();
        double radius = shape.getArcWidth() / 2;
        if (clip != null && clip.getMinX() > radius && clip.getMaxX() < width - radius
                && clip.getMinY() > radius && clip.getMaxY() < height - radius) return;

        var g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(SwingTheme.color("windowBorder"));
            g.setStroke(new BasicStroke(1));
            // Keep the stroke one device pixel wide, including at fractional Windows scaling.
            HiDPIUtils.paintAtScale1x(g, 0, 0, width, height, (target, x, y, w, h, scale) -> {
                double arc = Math.round(shape.getArcWidth() * scale) - 1;
                target.draw(new RoundRectangle2D.Double(x + .5, y + .5, w - 1, h - 1, arc, arc));
            });
        } finally { g.dispose(); }
    }
}
