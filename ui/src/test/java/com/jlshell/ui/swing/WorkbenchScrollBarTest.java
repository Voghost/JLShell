package com.jlshell.ui.swing;

import com.jlshell.ui.theme.AppTheme;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchScrollBarTest {
    @Test void trackStaysClearAndThumbGrowsWithoutResizingTheBar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var pane = new JScrollPane();
            for (var theme : new AppTheme[]{AppTheme.LIGHT, AppTheme.DARK}) {
                SwingTheme.install(theme, "#8573ff", null, 13);
                SwingTheme.update(pane);
                for (var bar : new JScrollBar[]{pane.getVerticalScrollBar(), pane.getHorizontalScrollBar()}) {
                    boolean vertical = bar.getOrientation() == JScrollBar.VERTICAL;
                    bar.setValues(25, 50, 0, 100);
                    bar.setSize(vertical ? 10 : 200, vertical ? 200 : 10);
                    bar.doLayout();
                    assertFalse(bar.isOpaque());
                    int idle = thumbPixels(bar, vertical);
                    assertTrue(idle > 0);
                    bar.dispatchEvent(new MouseEvent(bar, MouseEvent.MOUSE_MOVED, 0, 0,
                            bar.getWidth() / 2, bar.getHeight() / 2, 0, false));
                    int hover = thumbPixels(bar, vertical);
                    assertTrue(hover > idle && hover < 10);
                    assertEquals(25, bar.getValue());
                }
            }
        });
    }

    private static int thumbPixels(JScrollBar bar, boolean vertical) {
        var image = new BufferedImage(bar.getWidth(), bar.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            bar.paint(g);
        } finally {
            g.dispose();
        }
        int painted = 0;
        for (int i = 0; i < 10; i++) {
            assertEquals(0, image.getRGB(vertical ? i : 15, vertical ? 15 : i) >>> 24);
            int alpha = image.getRGB(vertical ? i : 100, vertical ? 100 : i) >>> 24;
            if (alpha > 0) painted++;
            assertTrue(alpha < 255);
        }
        return painted;
    }
}
