package com.jlshell.ui.swing;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.Dimension;
import static org.junit.jupiter.api.Assertions.*;

class WelcomeStripTest {
    @Test void wrappedToolsReserveHeightAndReturnToOneLine() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var strip = new WelcomeStrip(8);
            for (int width : new int[]{90, 110, 180}) {
                JButton tool = new JButton();
                tool.setPreferredSize(new Dimension(width, width == 90 ? 36 : 32));
                strip.add(tool);
            }
            for (int width : new int[]{396, 250, 140, 420}) {
                strip.measureAt(width);
                strip.setSize(strip.getPreferredSize());
                strip.doLayout();
                var last = strip.getComponent(2);
                assertEquals(width >= 396 ? 36 : width == 250 ? 80 : 124, strip.getHeight());
                assertEquals(strip.getHeight(), last.getY() + last.getHeight());
                for (var tool : strip.getComponents()) {
                    assertTrue(tool.getX() + tool.getWidth() <= width);
                    assertEquals(36, tool.getHeight());
                }
            }
        });
    }
}
