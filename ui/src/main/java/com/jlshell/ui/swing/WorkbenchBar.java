package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.HiDPIUtils;
import com.formdev.flatlaf.util.SystemInfo;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;

/** The two solid strips in a layered Windows peer can still use the desktop LCD text renderer. */
class WorkbenchBar extends JPanel {
    private BufferedImage strip;

    WorkbenchBar(LayoutManager layout) { super(layout); }

    @Override protected boolean isPaintingOrigin() {
        return SystemInfo.isWindows && WorkbenchGlass.active(getRootPane());
    }

    @Override public void paint(Graphics graphics) {
        if (!isPaintingOrigin() || !(graphics instanceof Graphics2D g) || isPaintingForPrint()) {
            strip = null;
            super.paint(graphics);
            return;
        }
        var transform = g.getTransform();
        if (transform.getShearX() != 0 || transform.getShearY() != 0 || transform.getScaleX() <= 0
                || transform.getScaleX() != transform.getScaleY()) {
            super.paint(graphics);
            return;
        }
        var dirty = g.getClipBounds();
        // Only the header and status line need an RGB surface. Paint at device
        // resolution and copy pixels 1:1, preserving the phase at 125% and 150%.
        HiDPIUtils.paintAtScale1x(g, this, (device, x, y, width, height, scale) -> {
            if (width <= 0 || height <= 0) return;
            // Avoid reallocating two strips for every pixel of a horizontal resize.
            if (strip == null || strip.getWidth() < width || strip.getHeight() != height) {
                strip = new BufferedImage((width + 255) & ~255, height, BufferedImage.TYPE_INT_RGB);
            }
            var rgb = strip.createGraphics();
            try {
                rgb.addRenderingHints(device.getRenderingHints());
                rgb.setFont(device.getFont());
                rgb.translate(transform.getTranslateX() - device.getTransform().getTranslateX(),
                        transform.getTranslateY() - device.getTransform().getTranslateY());
                rgb.scale(scale, scale);
                if (dirty != null) rgb.setClip(dirty);
                super.paint(rgb);
            } finally { rgb.dispose(); }
            device.drawImage(strip, x, y, x + width, y + height, 0, 0, width, height, null);
        });
    }
}
