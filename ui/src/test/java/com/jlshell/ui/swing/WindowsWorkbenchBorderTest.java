package com.jlshell.ui.swing;

import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.theme.AppTheme;
import java.awt.Color;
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

    @Test void modalOwnerKeepsItsThemeBehindTranslucentPixelsUntilTheMaterialReturns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : new AppTheme[]{AppTheme.DARK, AppTheme.LIGHT}) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                var root = new JRootPane();
                var border = new WindowsWorkbenchBorder();
                root.setGlassPane(border);
                border.setVisible(true);
                border.setSize(120, 80);
                WorkbenchGlass.setTransparency(root, 70);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                var style = WorkbenchGlass.style(root);
                var restores = new java.util.concurrent.atomic.AtomicInteger();
                TerminalBackdrop.watchModalOwner(root, restores::incrementAndGet);
                assertEquals(0, paintOwner(border).getRGB(5, 5));

                root.putClientProperty(SwingModalDialog.OWNER_BLOCKED, true);
                assertEquals(0, restores.get());
                var image = paintOwner(border);
                assertEquals(SwingTheme.color("frame").getRGB(), image.getRGB(5, 5));
                assertEquals(255, image.getRGB(40, 40) >>> 24);
                assertNotEquals(image.getRGB(5, 5), image.getRGB(40, 40));
                assertEquals(Color.RED.getRGB(), image.getRGB(80, 40));
                assertTrue(WorkbenchGlass.active(root));
                assertEquals(style, WorkbenchGlass.style(root));

                root.putClientProperty(SwingModalDialog.OWNER_BLOCKED, null);
                assertEquals(1, restores.get());
                assertEquals(255, paintOwner(border).getRGB(5, 5) >>> 24);
                WindowsWorkbenchBorder.setOwnerBacking(root, false);
                assertEquals(0, paintOwner(border).getRGB(5, 5));
                assertEquals(70, WorkbenchGlass.transparency(border));
            }
        });
    }

    private static BufferedImage paintOwner(WindowsWorkbenchBorder border) {
        var image = new BufferedImage(border.getWidth(), border.getHeight(), BufferedImage.TYPE_INT_ARGB_PRE);
        var g = image.createGraphics();
        try {
            g.setColor(new Color(0, 120, 220, 100));
            g.fillRect(20, 20, 40, 40);
            g.setColor(Color.RED);
            g.fillRect(70, 20, 40, 40);
            border.paint(g);
        } finally { g.dispose(); }
        return image;
    }

    @Test void outlineTracksTheThemeAndStaysOneDevicePixelAtFractionalScale() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : new AppTheme[]{AppTheme.LIGHT, AppTheme.DARK}) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                int line = SwingTheme.color("windowBorder").getRGB();
                assertNotEquals(SwingTheme.color("frame").getRGB(), line);
                for (double scale : new double[]{1, 1.25, 1.5, 1.75, 2}) {
                    var image = paint(scale, Frame.NORMAL, false, false);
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
        for (boolean layered : new boolean[]{false, true}) {
            assertEquals(0, paint(1, Frame.MAXIMIZED_BOTH, false, layered).getRGB(0, 50));
            assertEquals(0, paint(1, Frame.NORMAL, true, layered).getRGB(0, 50));
        }
    }

    @Test void layeredCornersBlendOverSolidCaptionButtonsAndBackMissingPixelsAtEveryDpi() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : new AppTheme[]{AppTheme.LIGHT, AppTheme.DARK}) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                for (double scale : new double[]{1, 1.25, 1.5, 1.75, 2}) {
                    int width = 322, height = 203;
                    int w = (int) Math.round(width * scale), h = (int) Math.round(height * scale);
                    int r = (int) Math.round(WindowsWindowCorners.RADIUS * scale);
                    var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
                    var g = image.createGraphics();
                    try {
                        // Opaque top including a red hover, missing bottom material,
                        // and a deliberately transparent body that must stay untouched.
                        g.setColor(Color.RED);
                        g.fillRect(0, 0, w, r + 1);
                        g.scale(scale, scale);
                        g.setClip(0, 0, width, height);
                        WindowsWorkbenchBorder.paintOutline(g, width, height, Frame.NORMAL, false, true);
                    } finally { g.dispose(); }
                    int line = SwingTheme.color("windowBorder").getRGB();
                    assertEquals(line, image.getRGB(w - 1, h / 2));
                    assertEquals(line, image.getRGB(w / 2, h - 1));
                    assertEquals(Color.RED.getRGB(), image.getRGB(w - r, r - 1));
                    assertEquals(0, image.getRGB(w / 2, h / 2));
                    for (int side = 0; side < 4; side++) {
                        int partial = 0;
                        for (int y = 0; y < r; y++) {
                            int previous = 0;
                            for (int x = 0; x < r; x++) {
                                int u = (side & 1) == 0 ? x : w - 1 - x;
                                int v = (side & 2) == 0 ? y : h - 1 - y;
                                int alpha = image.getRGB(u, v) >>> 24;
                                if (Math.hypot(r - x, r - y) <= r) assertEquals(255, alpha);
                                if (Math.hypot(r - x - 1, r - y - 1) >= r) assertEquals(0, alpha);
                                if (alpha > 0 && alpha < 255) partial++;
                                assertTrue(alpha >= previous, "No translucent pinholes inside the arc");
                                previous = alpha;
                            }
                        }
                        assertTrue(partial >= r, "The outer edge must have fractional coverage");
                    }
                }
            }
        });
    }

    @Test void repaintingTheCloseButtonOnlyTouchesTheClippedCorner() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var image = new BufferedImage(403, 250, BufferedImage.TYPE_INT_ARGB_PRE);
            var g = image.createGraphics();
            try {
                g.setColor(Color.RED);
                g.fillRect(0, 0, 403, 250);
                g.scale(1.25, 1.25);
                g.setClip(280, 0, 42, 30);
                WindowsWorkbenchBorder.paintOutline(g, 322, 200, Frame.NORMAL, false, true);
            } finally { g.dispose(); }
            assertEquals(0, image.getRGB(402, 0));
            assertEquals(SwingTheme.color("windowBorder").getRGB(), image.getRGB(402, 20));
            assertEquals(Color.RED.getRGB(), image.getRGB(0, 0));
            assertEquals(Color.RED.getRGB(), image.getRGB(349, 0));
            assertEquals(Color.RED.getRGB(), image.getRGB(402, 249));
        });
    }

    private static BufferedImage paint(double scale, int state, boolean fullScreen, boolean layered) {
        var image = new BufferedImage((int) (320 * scale), (int) (200 * scale), BufferedImage.TYPE_INT_ARGB_PRE);
        var g = image.createGraphics();
        try {
            g.scale(scale, scale);
            WindowsWorkbenchBorder.paintOutline(g, 320, 200, state, fullScreen, layered);
        } finally { g.dispose(); }
        return image;
    }
}
