package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatScrollBarUI;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Rectangle;
import javax.swing.JComponent;
import javax.swing.LookAndFeel;
import javax.swing.plaf.ComponentUI;

/** Leave the full FlatLaf hit area in place even when the thumb is narrow. */
public final class WorkbenchScrollBarUI extends FlatScrollBarUI {
    private static final Insets IDLE = new Insets(3, 3, 3, 3);

    public static ComponentUI createUI(JComponent component) {
        return new WorkbenchScrollBarUI();
    }

    @Override protected void installDefaults() {
        super.installDefaults();
        LookAndFeel.installProperty(scrollbar, "opaque", false);
    }

    @Override protected void paintTrack(Graphics g, JComponent c, Rectangle bounds) {
        // The underlying panel supplies the track, including on hover.
    }

    @Override protected void paintThumb(Graphics g, JComponent c, Rectangle bounds) {
        if (bounds.isEmpty() || !c.isEnabled()) return;
        boolean active = hoverTrack || isDragging;
        g.setColor(getThumbColor(c, active, isDragging));
        paintTrackOrThumb(g, c, bounds, active ? thumbInsets : IDLE, thumbArc);
    }
}
