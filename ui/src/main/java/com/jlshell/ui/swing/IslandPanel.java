package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.SystemInfo;
import javax.swing.JPanel;
import java.awt.AlphaComposite;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** Islands 的独立内容面板。逻辑像素与 Swing HiDPI 缩放共用，不产生离屏副本。 */
final class IslandPanel extends JPanel {
    private static final int RADIUS = 8;
    private static final Path2D CUTOUT = corner();
    private String color;
    private final String surround;

    IslandPanel(LayoutManager layout, String color) {
        this(layout, color, null);
    }

    static IslandPanel workbench(LayoutManager layout, String color, String surround) {
        return new IslandPanel(layout, color, SystemInfo.isWindows ? surround : null);
    }

    IslandPanel(LayoutManager layout, String color, String surround) {
        super(layout);
        this.color = color;
        this.surround = surround;
        setOpaque(false);
    }

    void setSurface(String color) {
        if (color.equals(this.color)) return;
        this.color = color;
        repaint();
    }

    private static Path2D corner() {
        var path = new Path2D.Double();
        double control = RADIUS * (1 - .5522847498);
        path.moveTo(0, 0);
        path.lineTo(RADIUS, 0);
        path.curveTo(control, 0, 0, control, 0, RADIUS);
        path.closePath();
        return path;
    }

    // 子控件（终端、目录树、滚动视口）独立重绘时也必须经过本层的圆角裁剪。
    @Override protected boolean isPaintingOrigin() { return true; }

    @Override
    public void paint(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            int glass = WorkbenchGlass.transparency(this);
            if (surround != null && getWidth() >= 2 * RADIUS && getHeight() >= 2 * RADIUS) {
                // A non-rectangular clip inhibits LCD glyphs and forces the software
                // pipeline to clip every child while a divider moves. Cut out only
                // the four corners, using the same alpha as the surrounding surface.
                var composite = g.getComposite();
                if (glass > 0) g.setComposite(AlphaComposite.Src);
                g.setColor(WorkbenchGlass.surface(SwingTheme.color(color), glass, .82));
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setComposite(composite);
                super.paint(g);
                if (glass > 0) g.setComposite(AlphaComposite.Src);
                g.setColor(WorkbenchGlass.surface(SwingTheme.color(surround), glass, "frame".equals(surround) ? 1 : .82));
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                for (int i = 0; i < 4; i++) {
                    if (g.hitClip(0, 0, RADIUS, RADIUS)) g.fill(CUTOUT);
                    g.translate(i % 2 == 0 ? getWidth() : getHeight(), 0);
                    g.rotate(Math.PI / 2);
                }
                return;
            }
            var shape = new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 2 * RADIUS, 2 * RADIUS);
            if (glass > 0) {
                // On Metal an antialiased translucent Src shape reads every tile back
                // from the GPU. Reuse the children's rounded clip for a single flat fill.
                g.clip(shape);
                var background = (Graphics2D) g.create();
                try {
                    background.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
                    background.setComposite(AlphaComposite.Src);
                    background.setColor(WorkbenchGlass.surface(SwingTheme.color(color), glass, .82));
                    background.fillRect(0, 0, getWidth(), getHeight());
                } finally { background.dispose(); }
            } else {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                var base = SwingTheme.color(color);
                // Popup cards blend over the already blurred menu, never clear its backing store.
                g.setColor(MenuGlass.hasBackdrop(this) ? WorkbenchGlass.tint(base, 46) : base);
                g.fill(shape);
                g.clip(shape);
            }
            super.paint(g);
        } finally { g.dispose(); }
    }
}
