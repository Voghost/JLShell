package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatLabelUI;
import com.formdev.flatlaf.util.HiDPIUtils;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.LinkedHashMap;
import javax.swing.*;
import static java.awt.RenderingHints.*;

/** Windows layered windows do not support LCD glyphs on their ARGB surface. */
final class WindowsTreeLabelUI extends FlatLabelUI {
    private final JTree tree;
    private final LinkedHashMap<Key, BufferedImage> labels = new LinkedHashMap<>(64, .75f, true);

    WindowsTreeLabelUI(JTree tree) {
        super(false);
        this.tree = tree;
    }

    private record Key(String text, Font font, Color ink, Color paper, Object aa, Object contrast,
                       double scale, int width, int height, int baseline) {}

    @Override protected void paintEnabledText(JLabel label, Graphics graphics, String text, int x, int y) {
        Object aa = UIManager.get(KEY_TEXT_ANTIALIASING);
        if (!WorkbenchGlass.active(tree.getRootPane()) || !(graphics instanceof Graphics2D g)
                || (aa != VALUE_TEXT_ANTIALIAS_LCD_HRGB && aa != VALUE_TEXT_ANTIALIAS_LCD_HBGR)
                || label.isPaintingForPrint() || g.getTransform().getShearX() != 0
                || g.getTransform().getShearY() != 0 || g.getTransform().getScaleX() <= 0
                || g.getTransform().getScaleX() != g.getTransform().getScaleY()) {
            super.paintEnabledText(label, graphics, text, x, y);
            return;
        }
        int span = Math.min(label.getWidth() - x, g.getFontMetrics().stringWidth(text)) + 4;
        if (span <= 0 || text.isEmpty()) return;
        Color paper = WorkbenchGlass.surface(SwingTheme.color("panel"), WorkbenchGlass.transparency(tree), .82);
        HiDPIUtils.paintAtScale1x(g, x - 2, 0, span, label.getHeight(), (device, dx, dy, w, h, scale) -> {
            if (w <= 0 || h <= 0) return;
            var key = new Key(text, g.getFont(), label.getForeground(), paper, aa,
                    UIManager.get(KEY_TEXT_LCD_CONTRAST), scale, w, h, y);
            var image = labels.get(key);
            if (image == null) {
                image = render(label, key);
                // One renderer serves the whole tree. Bound memory even with very long names.
                if (w * (long) h <= 32768) {
                    if (labels.size() >= 64) labels.pollFirstEntry();
                    labels.put(key, image);
                }
            }
            device.drawImage(image, dx, dy, null);
        });
    }

    private BufferedImage render(JLabel label, Key key) {
        var rgb = new BufferedImage(key.width, key.height, BufferedImage.TYPE_INT_RGB);
        var g = rgb.createGraphics();
        try {
            g.setColor(new Color(key.paper.getRGB()));
            g.fillRect(0, 0, key.width, key.height);
            g.scale(key.scale, key.scale);
            g.setFont(key.font);
            g.setRenderingHint(KEY_TEXT_ANTIALIASING, key.aa);
            if (key.contrast != null) g.setRenderingHint(KEY_TEXT_LCD_CONTRAST, key.contrast);
            super.paintEnabledText(label, g, key.text, 2, key.baseline);
        } finally { g.dispose(); }
        // Keep the original blur visible between glyphs. Remove the reference
        // background in premultiplied RGB, retaining the three subpixel coverages.
        var result = new BufferedImage(key.width, key.height, BufferedImage.TYPE_INT_ARGB_PRE);
        int[] source = ((DataBufferInt) rgb.getRaster().getDataBuffer()).getData();
        int[] target = ((DataBufferInt) result.getRaster().getDataBuffer()).getData();
        int red = key.paper.getRed(), green = key.paper.getGreen(), blue = key.paper.getBlue();
        for (int i = 0; i < source.length; i++) {
            int pixel = source[i];
            if (((pixel ^ key.paper.getRGB()) & 0xffffff) == 0) continue;
            int r = pixel >> 16 & 255, g0 = pixel >> 8 & 255, b = pixel & 255;
            int a = Math.max(coverage(r, red, key.ink.getRed()), Math.max(
                    coverage(g0, green, key.ink.getGreen()), coverage(b, blue, key.ink.getBlue())));
            target[i] = a << 24 | channel(r, red, a) << 16 | channel(g0, green, a) << 8 | channel(b, blue, a);
        }
        return result;
    }

    private static int coverage(int value, int base, int ink) {
        return Math.min(255, Math.abs(value - base) * 255 / Math.max(1, Math.abs(ink - base)));
    }

    private static int channel(int value, int base, int alpha) {
        return Math.clamp(value - (base * (255 - alpha) + 127) / 255, 0, alpha);
    }
}
