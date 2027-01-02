package com.jlshell.ui.swing;

import java.awt.*;
import javax.swing.*;

/** Shared visual elements for connection views. */
final class ConnectionUi {
    private ConnectionUi() {}

    static Color accent() { return UIManager.getColor("Component.focusColor"); }

    static Color tint(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha);
    }

    static Graphics2D smooth(Graphics graphics) {
        var g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return g;
    }

    static JPanel panel(LayoutManager layout) {
        var panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    static void tool(JButton button, WorkbenchIcon.Kind kind) {
        if (kind != null) button.setIcon(new WorkbenchIcon(kind));
        button.setIconTextGap(6);
        button.putClientProperty("jlshell.ideaForm", false);
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(6, 8, 6, 8));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }
}
