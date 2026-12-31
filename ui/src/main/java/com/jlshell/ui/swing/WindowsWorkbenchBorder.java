package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.HiDPIUtils;
import com.formdev.flatlaf.util.SystemInfo;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JRootPane;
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

    // Disabling an owner can reorder its separate acrylic HWND. Back the final
    // pixels, including terminal and plugin surfaces that replace their own alpha.
    static void setOwnerBacking(JRootPane root, boolean enabled) {
        if (enabled == Boolean.TRUE.equals(root.getClientProperty(WindowsWorkbenchBorder.class))) return;
        root.putClientProperty(WindowsWorkbenchBorder.class, enabled ? Boolean.TRUE : null);
        root.repaint();
    }

    static void paintOwnerBacking(JComponent target, Graphics graphics) {
        var root = target.getRootPane();
        if (root == null || !Boolean.TRUE.equals(root.getClientProperty(WindowsWorkbenchBorder.class))) return;
        var g = (Graphics2D) graphics.create();
        try {
            g.setComposite(AlphaComposite.DstOver);
            g.setColor(SwingTheme.color("frame"));
            g.fillRect(0, 0, target.getWidth(), target.getHeight());
        } finally { g.dispose(); }
    }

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
        paintOwnerBacking(this, graphics);
        if (SwingUtilities.getWindowAncestor(this) instanceof JFrame frame) {
            paintOutline(graphics, getWidth(), getHeight(), frame.getExtendedState(),
                    frame.getGraphicsConfiguration().getDevice().getFullScreenWindow() == frame, !frame.isOpaque());
        }
    }

    static void paintOutline(Graphics graphics, int width, int height, int state, boolean fullScreen) {
        paintOutline(graphics, width, height, state, fullScreen, false);
    }

    static void paintOutline(Graphics graphics, int width, int height, int state, boolean fullScreen, boolean layered) {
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
                if (layered) {
                    // The layered peer rounds its size to the nearest pixel. Swing's
                    // fillRect normalization can stop one pixel short at .5 scale phases.
                    paintLayeredFrame(target, (int) Math.round(width * scale), (int) Math.round(height * scale),
                            (int) Math.round(radius * scale));
                    return;
                }
                double arc = Math.round(shape.getArcWidth() * scale) - 1;
                target.draw(new RoundRectangle2D.Double(x + .5, y + .5, w - 1, h - 1, arc, arc));
            });
        } finally { g.dispose(); }
    }

    private static void paintLayeredFrame(Graphics2D g, int w, int h, int radius) {
        int r = Math.min(radius, Math.min(w, h) / 2);
        if (r < 2) return;
        // Swing also clips the glass pane to the fractional logical bounds.
        // Include the final device pixel when repainting the right or bottom edge.
        if (g.getClip() instanceof Rectangle2D clip && (clip.getMaxX() > w - 1 || clip.getMaxY() > h - 1)) {
            g.setClip(clip.getBounds());
        }
        g.fillRect(r, 0, w - 2 * r, 1);
        g.fillRect(r, h - 1, w - 2 * r, 1);
        g.fillRect(0, r, 1, h - 2 * r);
        g.fillRect(w - 1, r, 1, h - 2 * r);
        var inner = outsideArc(r, 1);
        var outer = outsideArc(r, 0);
        Color line = g.getColor();
        Color fill = SwingTheme.color("frame");
        for (int i = 0; i < 4; i++) {
            boolean right = (i & 1) != 0, bottom = (i & 2) != 0;
            if (!g.hitClip(right ? w - r : 0, bottom ? h - r : 0, r, r)) continue;
            var corner = (Graphics2D) g.create();
            try {
                corner.translate(right ? w : 0, bottom ? h : 0);
                corner.scale(right ? -1 : 1, bottom ? -1 : 1);
                // Back any gaps between the material and a solid bar. Preserve the
                // actual caption (including the hovered close button) and status.
                corner.setComposite(AlphaComposite.DstOver);
                corner.setColor(fill);
                corner.fillRect(0, 0, r, r);
                corner.setComposite(AlphaComposite.SrcOver);
                corner.setColor(line);
                corner.fill(inner);
                // Erase the outside of the arc *after* painting the opaque strips.
                // A rounded clip or an AA stroke alone leaves the strips square.
                corner.setComposite(AlphaComposite.Clear);
                corner.fill(outer);
            } finally { corner.dispose(); }
        }
    }

    private static Path2D outsideArc(int radius, int inset) {
        var path = new Path2D.Double();
        path.moveTo(0, 0);
        path.lineTo(radius, 0);
        int diameter = 2 * (radius - inset);
        path.append(new Arc2D.Double(inset, inset, diameter, diameter, 90, 90, Arc2D.OPEN), true);
        path.lineTo(0, radius);
        path.closePath();
        return path;
    }
}
