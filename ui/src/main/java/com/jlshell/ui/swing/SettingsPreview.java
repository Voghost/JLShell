package com.jlshell.ui.swing;

import javax.swing.JComponent;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/** A local sample window. Its backdrop stays independent of the live window and the desktop. */
abstract class SettingsPreview extends JComponent {
    static final int INSET = 14;

    SettingsPreview() {
        setAlignmentX(LEFT_ALIGNMENT);
        setOpaque(false);
    }

    @Override protected final void paintComponent(Graphics graphics) {
        int width = getWidth(), height = getHeight();
        if (width <= INSET * 2 || height <= INSET * 2) return;
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new LinearGradientPaint(0, height, width, 0, new float[]{0, .55f, 1},
                    new Color[]{SwingTheme.color("tabBorder"), SwingTheme.color("headerTint"),
                            SwingTheme.color("tabSelection")}));
            g.fillRoundRect(0, 0, width, height, 22, 22);
            g.translate(INSET, INSET);
            width -= 2 * INSET;
            height -= 2 * INSET;
            var pane = new RoundRectangle2D.Float(0, 0, width, height, 16, 16);
            g.setColor(new Color(0, 0, 0, 35));
            g.fillRoundRect(0, 3, width, height, 16, 16);
            Shape clip = g.getClip();
            g.clip(pane);
            paintSample(g, width, height);
            g.setClip(clip);
            g.setColor(new Color(255, 255, 255, 65));
            g.draw(pane);
        } finally { g.dispose(); }
    }

    abstract void paintSample(Graphics2D g, int width, int height);

    static void dots(Graphics2D g, Color color, int center) {
        g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 110));
        for (int i = 0; i < 3; i++) g.fillOval(12 + 11 * i, center - 3, 6, 6);
    }

    static int titleHeight(FontMetrics metrics) {
        return Math.max(28, metrics.getHeight() + 10);
    }

    static int baseline(FontMetrics metrics, int center) {
        return center + (metrics.getAscent() - metrics.getDescent()) / 2;
    }
}
