package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatTextFieldUI;
import com.formdev.flatlaf.util.Graphics2DProxy;
import com.formdev.flatlaf.util.SystemInfo;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static java.awt.RenderingHints.*;

/** Render small text runs at native resolution. Swing still owns layout, selection and input. */
final class WindowsGlassText extends Graphics2DProxy {
    private final Raster raster;

    static final class FieldUI extends FlatTextFieldUI {
        @Override protected void paintSafely(Graphics g) {
            var field = getComponent();
            // Let Swing handle selected and composed input in its own colours.
            super.paintSafely(field.getSelectionStart() == field.getSelectionEnd()
                    ? wrap(field, g, field.getBackground()) : g);
        }
    }

    static Graphics wrap(JComponent c, Graphics graphics, Color paper) {
        if (!SystemInfo.isWindows || !(graphics instanceof Graphics2D g) || paper == null
                || graphics instanceof WindowsGlassText || c.isPaintingForPrint()
                || !WorkbenchGlass.active(c.getRootPane())
                || g.getTransform().getType() > AffineTransform.TYPE_TRANSLATION)
            return graphics;
        return onGlass(g, paper, false);
    }

    // The host owns this paint boundary, including HTML views, renderers and dynamically added rows.
    static Graphics plugin(JComponent host, Graphics graphics) {
        if (!(graphics instanceof Graphics2D g) || graphics instanceof WindowsGlassText
                || host.isPaintingForPrint()) return graphics;
        applyHints(g);
        if (!WorkbenchGlass.active(host.getRootPane())) return g;
        return onGlass(g, SwingTheme.color("canvas"), true);
    }

    static void applyHints(Graphics2D g) {
        Object aa = UIManager.get(KEY_TEXT_ANTIALIASING);
        if (aa != null) g.setRenderingHint(KEY_TEXT_ANTIALIASING, aa);
        Object contrast = UIManager.get(KEY_TEXT_LCD_CONTRAST);
        if (contrast != null) g.setRenderingHint(KEY_TEXT_LCD_CONTRAST, contrast);
    }

    private static Graphics onGlass(Graphics2D g, Color paper, boolean plugin) {
        Object aa = UIManager.get(KEY_TEXT_ANTIALIASING);
        if (paper == null || (aa != VALUE_TEXT_ANTIALIAS_LCD_HRGB && aa != VALUE_TEXT_ANTIALIAS_LCD_HBGR))
            return g;
        return new WindowsGlassText(g, new Raster(paper, plugin));
    }

    private WindowsGlassText(Graphics2D delegate, Raster raster) {
        super(delegate);
        this.raster = raster;
    }

    @Override public Graphics create() {
        return new WindowsGlassText((Graphics2D) super.create(), raster);
    }

    @Override public Graphics create(int x, int y, int width, int height) {
        return new WindowsGlassText((Graphics2D) super.create(x, y, width, height), raster);
    }

    @Override public void drawString(String text, int x, int y) {
        drawString(text, (float) x, (float) y);
    }

    @Override public void drawChars(char[] data, int offset, int length, int x, int y) {
        if (raster.plugin && length <= 2048) drawString(new String(data, offset, length), x, y);
        else super.drawChars(data, offset, length, x, y);
    }

    @Override public void drawString(String text, float x, float y) {
        if (text.isEmpty()) return;
        var transform = getTransform();
        double scale = transform.getScaleX();
        if (!(getPaint() instanceof Color ink) || ink.getAlpha() != 255 || getFont().getSize2D() > 16
                || !AlphaComposite.SrcOver.equals(getComposite()) || text.length() > 2048
                || getFont().isTransformed() || scale < 1 || scale > (raster.plugin ? 2 : 1)
                || transform.getScaleY() != scale || transform.getShearX() != 0 || transform.getShearY() != 0
                || (raster.plugin && (!raster.contrasts(ink) || mayContainEmoji(text)))) {
            super.drawString(text, x, y);
            return;
        }
        var metrics = getFontMetrics();
        var area = new Rectangle(Math.round(x) - 2, Math.round(y) - metrics.getAscent() - 2,
                metrics.stringWidth(text) + 4, metrics.getHeight() + 4);
        var clip = getClipBounds();
        if (clip != null) area = area.intersection(clip);
        if (area.isEmpty()) return;
        // Keep glyph origins independent of the dirty rectangle, including at 125%/150% DPI.
        double tx = transform.getTranslateX(), ty = transform.getTranslateY();
        int left = (int) Math.floor(tx + area.x * scale), top = (int) Math.floor(ty + area.y * scale);
        int width = (int) Math.ceil(tx + area.getMaxX() * scale) - left;
        int height = (int) Math.ceil(ty + area.getMaxY() * scale) - top;
        if (width <= 0 || height <= 0 || width > 4096 || height > 128) {
            super.drawString(text, x, y);
            return;
        }
        raster.ensureSize(width, height);
        var g = raster.rgb.createGraphics();
        try {
            g.setColor(raster.paper);
            g.fillRect(0, 0, width, height);
            g.translate(tx - left, ty - top);
            g.scale(scale, scale);
            g.setColor(ink);
            g.setFont(getFont());
            applyHints(g);
            Object metricsHint = getRenderingHint(KEY_FRACTIONALMETRICS);
            if (metricsHint != null) g.setRenderingHint(KEY_FRACTIONALMETRICS, metricsHint);
            g.drawString(text, x, y);
        } finally { g.dispose(); }
        var edges = scale == 1 ? WindowsLabelUI.Edges.CRISP : WindowsLabelUI.Edges.NEUTRAL;
        WindowsLabelUI.transferText(raster.rgb, raster.alpha, width, height, raster.paper, ink, edges);
        if (scale == 1 && tx == Math.rint(tx) && ty == Math.rint(ty)) {
            drawImage(raster.alpha, area.x, area.y, area.x + width, area.y + height, 0, 0, width, height, null);
        } else {
            // Changing the original graphics' scale would invalidate the next run's font metrics.
            var device = (Graphics2D) super.create();
            try {
                device.setTransform(new AffineTransform());
                device.drawImage(raster.alpha, left, top, left + width, top + height, 0, 0, width, height, null);
            } finally { device.dispose(); }
        }
    }

    // A single-colour mask would flatten colour emoji and joined glyphs.
    private static boolean mayContainEmoji(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch) || ch == 0xfe0f) return true;
        }
        return false;
    }

    // Never retain plugin content or typed text between paints. All graphics copies for one paint
    // share two bounded buffers instead of allocating a pair per cell or Markdown span.
    private static final class Raster {
        final Color paper;
        final boolean plugin;
        BufferedImage rgb, alpha;

        Raster(Color paper, boolean plugin) {
            this.paper = new Color(paper.getRGB());
            this.plugin = plugin;
        }

        boolean contrasts(Color ink) {
            // The mask needs all three channels. A near-zero denominator can wipe out
            // saturated syntax colours or selection text that matches the reference paper.
            return Math.abs(ink.getRed() - paper.getRed()) >= 16
                    && Math.abs(ink.getGreen() - paper.getGreen()) >= 16
                    && Math.abs(ink.getBlue() - paper.getBlue()) >= 16;
        }

        void ensureSize(int w, int h) {
            if (rgb != null && w <= rgb.getWidth() && h <= rgb.getHeight()) return;
            if (plugin) {
                w = Math.max(rgb == null ? 0 : rgb.getWidth(), Math.ceilDiv(w, 128) * 128);
                h = Math.max(rgb == null ? 0 : rgb.getHeight(), Math.ceilDiv(h, 16) * 16);
            }
            rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            alpha = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        }
    }
}
