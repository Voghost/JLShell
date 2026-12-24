package com.jlshell.ui.swing;

import java.awt.*;
import java.awt.image.BufferedImage;

/** Only the four antialiased corners need rasterizing again when the theme changes. */
final class WelcomeCardPainter {
    private static final int CORNER = 12;
    private static final int SIZE = CORNER * 2 + 1;
    private static final int[] SOURCE = {0, CORNER, CORNER + 1, SIZE};
    private static final Stroke STANDARD = new BasicStroke();
    private BufferedImage tile;
    private Color fill, line;

    void paint(Graphics2D g, int w, int h, Color paper, Color stroke, boolean cache) {
        var transform = g.getTransform();
        if (!cache || w < SIZE || h < SIZE || !AlphaComposite.SrcOver.equals(g.getComposite())
                || transform.getType() > java.awt.geom.AffineTransform.TYPE_TRANSLATION
                || transform.getTranslateX() != Math.rint(transform.getTranslateX())
                || transform.getTranslateY() != Math.rint(transform.getTranslateY())
                || !STANDARD.equals(g.getStroke())
                || g.getRenderingHint(RenderingHints.KEY_STROKE_CONTROL) == RenderingHints.VALUE_STROKE_PURE) {
            vector(g, w, h, paper, stroke);
            return;
        }
        if (tile == null || !paper.equals(fill) || !stroke.equals(line)) {
            tile = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB_PRE);
            fill = paper;
            line = stroke;
            var raster = tile.createGraphics();
            try { vector(raster, SIZE, SIZE, paper, stroke); }
            finally { raster.dispose(); }
        }
        // Stretch only the flat one-pixel strips. Paint the centre directly, without
        // allocating a bitmap the size of the card or stretching any text.
        g.setColor(paper);
        g.fillRect(CORNER, CORNER, w - 2 * CORNER, h - 2 * CORNER);
        int[] x = {0, CORNER, w - CORNER, w};
        int[] y = {0, CORNER, h - CORNER, h};
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                if (row == 1 && col == 1) continue;
                g.drawImage(tile, x[col], y[row], x[col + 1], y[row + 1],
                        SOURCE[col], SOURCE[row], SOURCE[col + 1], SOURCE[row + 1], null);
            }
        }
    }

    private static void vector(Graphics2D g, int w, int h, Color paper, Color stroke) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(paper);
        g.fillRoundRect(0, 0, w - 1, h - 1, 20, 20);
        g.setColor(stroke);
        g.drawRoundRect(0, 0, w - 1, h - 1, 20, 20);
    }
}
