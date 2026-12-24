package com.jlshell.ui.swing;

import javax.swing.JPanel;
import java.awt.Component;
import java.awt.Dimension;

/** Measure the rows before the scrollable welcome canvas chooses its height. */
final class WelcomeStrip extends JPanel {
    private final int gap;
    private int available;

    WelcomeStrip(int gap) {
        super(null);
        this.gap = gap;
        setOpaque(false);
    }

    void measureAt(int width) {
        available = width;
    }

    @Override public Dimension getPreferredSize() {
        return new Dimension(available, rows(available, false));
    }

    @Override public void doLayout() {
        rows(getWidth(), true);
    }

    private int rows(int width, boolean layout) {
        int height = 0;
        for (Component child : getComponents()) {
            if (child.isVisible()) height = Math.max(height, child.getPreferredSize().height);
        }
        int x = 0, y = 0;
        for (Component child : getComponents()) {
            if (!child.isVisible()) continue;
            int w = Math.min(width, child.getPreferredSize().width);
            if (x > 0 && x + w > width) {
                x = 0;
                y += height + 8;
            }
            if (layout) child.setBounds(x, y, w, height);
            x += w + gap;
        }
        return y + height;
    }
}
