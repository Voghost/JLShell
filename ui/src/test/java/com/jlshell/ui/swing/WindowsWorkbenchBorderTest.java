package com.jlshell.ui.swing;

import com.jlshell.ui.theme.AppTheme;
import java.awt.Frame;
import java.awt.image.BufferedImage;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WindowsWorkbenchBorderTest {
    @Test void overlayDoesNotInterceptClicksOrFocus() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var body = new JPanel();
            root.setContentPane(body);
            var border = new WindowsWorkbenchBorder();
            root.setGlassPane(border);
            border.setVisible(true);
            root.setSize(320, 200);
            root.doLayout();
            assertFalse(border.isFocusable());
            assertFalse(border.isOpaque());
            assertFalse(border.contains(0, 0));
            assertSame(body, SwingUtilities.getDeepestComponentAt(root, 160, 100));
        });
    }

    @Test void outlineTracksTheThemeAndStaysOneDevicePixelAtFractionalScale() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : new AppTheme[]{AppTheme.LIGHT, AppTheme.DARK}) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                int line = SwingTheme.color("windowBorder").getRGB();
                assertNotEquals(SwingTheme.color("frame").getRGB(), line);
                for (double scale : new double[]{1, 1.25, 1.5, 1.75, 2}) {
                    var image = paint(scale, Frame.NORMAL, false);
                    int right = image.getWidth() - 1, bottom = image.getHeight() - 1;
                    assertEquals(0, image.getRGB(0, 0));
                    assertEquals(0, image.getRGB(right, bottom));
                    assertEquals(line, image.getRGB(0, 50));
                    assertEquals(line, image.getRGB(right, 50));
                    assertEquals(line, image.getRGB(50, 0));
                    assertEquals(line, image.getRGB(50, bottom));
                    assertEquals(0, image.getRGB(1, 50));
                    assertEquals(0, image.getRGB(right - 1, 50));
                    assertEquals(0, image.getRGB(50, 1));
                    assertEquals(0, image.getRGB(50, bottom - 1));
                }
            }
        });
    }

    @Test void maximizedAndFullScreenWindowsHaveNoOutline() {
        assertEquals(0, paint(1, Frame.MAXIMIZED_BOTH, false).getRGB(0, 50));
        assertEquals(0, paint(1, Frame.NORMAL, true).getRGB(0, 50));
    }

    private static BufferedImage paint(double scale, int state, boolean fullScreen) {
        var image = new BufferedImage((int) (320 * scale), (int) (200 * scale), BufferedImage.TYPE_INT_ARGB_PRE);
        var g = image.createGraphics();
        try {
            g.scale(scale, scale);
            WindowsWorkbenchBorder.paintOutline(g, 320, 200, state, fullScreen);
        } finally { g.dispose(); }
        return image;
    }
}
