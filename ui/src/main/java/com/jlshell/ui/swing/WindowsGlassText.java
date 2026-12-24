package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatTextFieldUI;
import com.formdev.flatlaf.util.Graphics2DProxy;
import com.formdev.flatlaf.util.SystemInfo;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static java.awt.RenderingHints.*;

/** Render small text runs at native resolution. Swing still owns layout, selection and input. */
final class WindowsGlassText extends Graphics2DProxy {
    private final Color paper;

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
                || c.isPaintingForPrint() || !WorkbenchGlass.active(c.getRootPane())
                || g.getTransform().getType() > java.awt.geom.AffineTransform.TYPE_TRANSLATION)
            return graphics;
        Object aa = UIManager.get(KEY_TEXT_ANTIALIASING);
        if (aa != VALUE_TEXT_ANTIALIAS_LCD_HRGB && aa != VALUE_TEXT_ANTIALIAS_LCD_HBGR) return graphics;
        return new WindowsGlassText(g, paper);
    }

    private WindowsGlassText(Graphics2D delegate, Color paper) {
        super(delegate);
        this.paper = paper;
    }

    @Override public Graphics create() {
        return new WindowsGlassText((Graphics2D) super.create(), paper);
    }

    @Override public Graphics create(int x, int y, int width, int height) {
        return new WindowsGlassText((Graphics2D) super.create(x, y, width, height), paper);
    }

    @Override public void drawString(String text, int x, int y) {
        drawString(text, (float) x, (float) y);
    }

    @Override public void drawString(String text, float x, float y) {
        if (text.isEmpty()) return;
        if (!(getPaint() instanceof Color ink) || ink.getAlpha() != 255 || getFont().getSize2D() > 16
                || !AlphaComposite.SrcOver.equals(getComposite()) || text.length() > 2048
                || getTransform().getType() > java.awt.geom.AffineTransform.TYPE_TRANSLATION) {
            super.drawString(text, x, y);
            return;
        }
        var metrics = getFontMetrics();
        var area = new Rectangle(Math.round(x) - 2, Math.round(y) - metrics.getAscent() - 2,
                metrics.stringWidth(text) + 4, metrics.getHeight() + 4);
        var clip = getClipBounds();
        if (clip != null) area = area.intersection(clip);
        if (area.isEmpty()) return;
        // Do not cache user input. Rasterize only the portion visible in this field.
        var rgb = new BufferedImage(area.width, area.height, BufferedImage.TYPE_INT_RGB);
        var g = rgb.createGraphics();
        try {
            g.setColor(new Color(paper.getRGB()));
            g.fillRect(0, 0, area.width, area.height);
            g.setColor(ink);
            g.setFont(getFont());
            g.setRenderingHint(KEY_TEXT_ANTIALIASING, UIManager.get(KEY_TEXT_ANTIALIASING));
            Object contrast = UIManager.get(KEY_TEXT_LCD_CONTRAST);
            if (contrast != null) g.setRenderingHint(KEY_TEXT_LCD_CONTRAST, contrast);
            g.drawString(text, x - area.x, y - area.y);
        } finally { g.dispose(); }
        drawImage(WindowsLabelUI.transparentText(rgb, paper, ink, WindowsLabelUI.Edges.CRISP), area.x, area.y, null);
    }
}
