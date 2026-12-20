package com.jlshell.ui.swing;

import javax.swing.Icon;
import java.awt.*;

/** Shared monochrome actions for file browsers and file dialogs. */
record FileActionIcon(String action) implements Icon {
    public int getIconWidth() { return 16; } public int getIconHeight() { return 16; }
    public void paintIcon(Component c, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create(); g.translate(x, y);
        g.setColor(SwingTheme.iconColor(c));
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        if (action.equals("tree")) {
            g.drawRoundRect(2, 1, 4, 3, 1, 1); g.drawLine(4, 4, 4, 13);
            g.drawLine(4, 7, 9, 7); g.drawLine(4, 13, 9, 13);
            g.drawRoundRect(9, 5, 5, 4, 1, 1); g.drawRoundRect(9, 11, 5, 4, 1, 1);
        } else if (action.equals("home")) {
            g.drawPolyline(new int[]{2, 8, 14}, new int[]{7, 2, 7}, 3); g.drawPolyline(new int[]{4, 4, 12, 12}, new int[]{6, 14, 14, 6}, 4); g.drawRect(7, 9, 3, 5);
        } else if (action.equals("up")) {
            // Balanced parent-directory arrow, centred in the same 16px icon box.
            g.draw(new java.awt.geom.Line2D.Double(8, 13, 8, 3));
            java.awt.geom.Path2D arrow = new java.awt.geom.Path2D.Double();
            arrow.moveTo(3.5, 7.5); arrow.lineTo(8, 3); arrow.lineTo(12.5, 7.5);
            g.draw(arrow);
        } else if (action.equals("checksum")) {
            g.drawLine(6, 2, 4, 14); g.drawLine(12, 2, 10, 14);
            g.drawLine(2, 6, 14, 6); g.drawLine(2, 10, 14, 10);
        } else {
            boolean down = action.equals("download");
            g.drawLine(8, 3, 8, 11);
            g.drawLine(8, down ? 11 : 3, 4, 7); g.drawLine(8, down ? 11 : 3, 12, 7);
            g.drawPolyline(new int[]{2, 2, 14, 14}, new int[]{11, 14, 14, 11}, 4);
        }
        g.dispose();
    }
}
