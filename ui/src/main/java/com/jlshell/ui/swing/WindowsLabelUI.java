package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatLabelUI;
import com.formdev.flatlaf.util.HiDPIUtils;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.LinkedHashMap;
import javax.swing.*;
import static java.awt.RenderingHints.*;

/** Windows layered windows do not support LCD glyphs on their ARGB surface.
 * Opt in only for text over known workbench surfaces. Keep FlatLaf's delegate elsewhere. */
class WindowsLabelUI extends FlatLabelUI {
    private final JComponent owner;
    private final String surface;
    private final int capacity;
    private LinkedHashMap<Key, BufferedImage> labels;

    WindowsLabelUI(JComponent owner, String surface, int capacity) {
        super(false);
        this.owner = owner;
        this.surface = surface;
        this.capacity = capacity;
    }

    static void installCanvasLabel(JLabel label) {
        install(label, "canvas");
    }

    static void install(JLabel label, String surface) {
        if (com.formdev.flatlaf.util.SystemInfo.isWindows && label.getClass() == JLabel.class
                && label.getUI() != null && label.getUI().getClass() == FlatLabelUI.class) {
            // Installing a UI can replace theme colours marked as UIResource,
            // including secondary text in the welcome screen and settings.
            Color foreground = label.getForeground();
            label.setUI(new WindowsLabelUI(label, surface, 1));
            label.setForeground(foreground);
        }
    }

    void reinstall(JLabel label) {
        install(label, surface);
    }

    @Override public void paint(Graphics graphics, JComponent c) {
        // BasicHTML paints its own lines and bypasses paintEnabledText.
        if (c.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey) != null)
            graphics = WindowsGlassText.wrap(c, graphics, SwingTheme.color(surface));
        super.paint(graphics, c);
    }

    private record Key(String text, Font font, Color ink, Color paper, Object aa, Object contrast,
                       double scale, int width, int height, int baseline) {}

    @Override protected void paintEnabledText(JLabel label, Graphics graphics, String text, int x, int y) {
        Object aa = UIManager.get(KEY_TEXT_ANTIALIASING);
        if (!WorkbenchGlass.active(owner.getRootPane()) || !(graphics instanceof Graphics2D g)
                || ("frame".equals(surface) && g.getTransform().getScaleX() != 1)
                || (aa != VALUE_TEXT_ANTIALIAS_LCD_HRGB && aa != VALUE_TEXT_ANTIALIAS_LCD_HBGR)
                || label.isOpaque() || label.getForeground().getAlpha() != 255
                || label.getDisplayedMnemonicIndex() >= 0
                || label.isPaintingForPrint() || g.getTransform().getShearX() != 0
                || g.getTransform().getShearY() != 0 || g.getTransform().getScaleX() <= 0
                || g.getTransform().getScaleX() != g.getTransform().getScaleY()) {
            super.paintEnabledText(label, graphics, text, x, y);
            return;
        }
        int span = Math.min(label.getWidth() - x, label.getFontMetrics(g.getFont()).stringWidth(text)) + 4;
        if (span <= 0 || text.isEmpty()) return;
        Color paper = WorkbenchGlass.surface(SwingTheme.color(surface), WorkbenchGlass.transparency(owner), .82);
        HiDPIUtils.paintAtScale1x(g, x - 2, 0, span, label.getHeight(), (device, dx, dy, w, h, scale) -> {
            if (w <= 0 || h <= 0) return;
            var key = new Key(text, g.getFont(), label.getForeground(), paper, aa,
                    UIManager.get(KEY_TEXT_LCD_CONTRAST), scale, w, h, y);
            var image = labels == null ? null : labels.get(key);
            if (image == null) {
                image = render(label, key);
                // One renderer serves the whole tree. Bound memory even with very long names.
                if (w * (long) h <= 32768) {
                    if (labels == null) labels = new LinkedHashMap<>(capacity, .75f, true);
                    if (labels.size() >= capacity) labels.pollFirstEntry();
                    labels.put(key, image);
                }
            }
            device.drawImage(image, dx, dy, null);
        });
    }

    boolean preserveSubpixels() { return false; }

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
        boolean small = key.scale == 1 && key.font.getSize2D() <= 16;
        return transparentText(rgb, key.paper, key.ink, small ? Edges.CRISP
                : preserveSubpixels() ? Edges.LCD : Edges.NEUTRAL);
    }

    enum Edges { NEUTRAL, LCD, CRISP }

    static BufferedImage transparentText(BufferedImage rgb, Color paper, Color ink, Edges edges) {
        var result = new BufferedImage(rgb.getWidth(), rgb.getHeight(), BufferedImage.TYPE_INT_ARGB_PRE);
        transferText(rgb, result, rgb.getWidth(), rgb.getHeight(), paper, ink, edges);
        return result;
    }

    // A plugin paint pass reuses the same scratch images across many short HTML and grid runs.
    static void transferText(BufferedImage rgb, BufferedImage result, int width, int height,
                             Color paper, Color ink, Edges edges) {
        int[] source = ((DataBufferInt) rgb.getRaster().getDataBuffer()).getData();
        int[] target = ((DataBufferInt) result.getRaster().getDataBuffer()).getData();
        int red = paper.getRed(), green = paper.getGreen(), blue = paper.getBlue();
        int stride = rgb.getWidth();
        for (int y = 0; y < height; y++) {
            int end = y * stride + width;
            for (int i = y * stride; i < end; i++) {
                int pixel = source[i];
                if (((pixel ^ paper.getRGB()) & 0xffffff) == 0) {
                    target[i] = 0;
                    continue;
                }
                int r = pixel >> 16 & 255, g0 = pixel >> 8 & 255, b = pixel & 255;
                int cr = coverage(r, red, ink.getRed()), cg = coverage(g0, green, ink.getGreen());
                int cb = coverage(b, blue, ink.getBlue());
                if (edges == Edges.LCD) {
                    // Preserve the connection tree's existing HiDPI rendering.
                    int a = Math.max(cr, Math.max(cg, cb));
                    target[i] = a << 24 | channel(r, red, a) << 16 | channel(g0, green, a) << 8 | channel(b, blue, a);
                } else {
                    // At 1x prefer the centre sample of the hinted glyph, with a
                    // small contrast boost. One alpha keeps edges neutral on glass.
                    int a = edges == Edges.CRISP ? smallTextAlpha(cr, cg, cb) : (cr + 2 * cg + cb + 2) / 4;
                    target[i] = a << 24 | premultiply(ink.getRed(), a) << 16 | premultiply(ink.getGreen(), a) << 8
                            | premultiply(ink.getBlue(), a);
                }
            }
        }
    }

    private static int smallTextAlpha(int red, int green, int blue) {
        int coverage = (red + 6 * green + blue + 4) / 8;
        // Keep hairlines while removing the faint outer halo on either side of a stem.
        return Math.clamp(coverage + coverage / 4 - 18, 0, 255);
    }

    private static int coverage(int value, int base, int ink) {
        return Math.min(255, Math.abs(value - base) * 255 / Math.max(1, Math.abs(ink - base)));
    }

    private static int channel(int value, int base, int alpha) {
        return Math.clamp(value - (base * (255 - alpha) + 127) / 255, 0, alpha);
    }

    private static int premultiply(int value, int alpha) {
        return (value * alpha + 127) / 255;
    }
}
