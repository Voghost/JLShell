package com.jlshell.terminal.support;

import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.JediTerminal;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import java.awt.Graphics;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerminalViewportRenderingTest {
    @Test void cachedTerminalMatchesFullPaintDuringScrollOutputAndResize() throws Exception {
        compareWithFullPaint(false);
    }

    @Test void translucentCacheMatchesFullPaintAcrossScrollAndBackdropChanges() throws Exception {
        compareWithFullPaint(true);
    }

    private static void compareWithFullPaint(boolean glass) throws Exception {
        var original = RefreshableTerminalPanel.class.getDeclaredMethod("paintGridViewport", Graphics.class);
        original.setAccessible(true);
        var cacheField = RefreshableTerminalPanel.class.getDeclaredField("viewportCache");
        cacheField.setAccessible(true);
        var surfaceField = TerminalViewportCache.class.getDeclaredField("surface");
        surfaceField.setAccessible(true);
        SwingExecutors.runOnEdtAsync(() -> {
            for (int scale : new int[]{1, 2, 0}) {
                if (scale == 0 && java.awt.GraphicsEnvironment.isHeadless()) continue;
                var scheme = TerminalColorScheme.dark().withOpacity(glass ? .73 : 1);
                var settings = new JlshellSettingsProvider(new FontProfile("Monospaced", 14, false, 1.2), scheme);
                var style = new StyleState(); style.setDefaultStyle(settings.defaultTextStyle());
                var buffer = new TerminalTextBuffer(70, 12, style);
                var panel = new RefreshableTerminalPanel(settings, buffer, style, settings, key -> key, new TerminalWheelInput(true));
                var root = new javax.swing.JRootPane();
                root.setContentPane(panel);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, glass);
                int transparency = glass ? java.awt.Transparency.TRANSLUCENT : java.awt.Transparency.OPAQUE;
                int type = glass ? BufferedImage.TYPE_INT_ARGB_PRE : BufferedImage.TYPE_INT_RGB;
                var bar = new javax.swing.JScrollBar(); panel.init(bar); panel.setSize(panel.getPreferredSize());
                var terminal = new JediTerminal(panel, buffer, style); panel.setCoordAccessor(terminal);
                try {
                    for (int i = 0; i < 80; i++) {
                        terminal.characterAttributes(i % 3 == 0 ? new TextStyle(TerminalColor.rgb(30, 180, 200), null) : settings.defaultTextStyle());
                        terminal.writeCharacters("row=" + i + " INFO 测试日志 WARN timeout ERROR failed");
                        terminal.carriageReturn(); terminal.newLine();
                    }
                    for (int i = 0; i < (scale == 0 ? 220 : 45); i++) {
                        if (glass && i == 8) settings.updateColorScheme(scheme.withOpacity(.32));
                        if (glass && i == 12) root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
                        if (glass && i == 15) root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                        if (i == 25) { terminal.writeCharacters("new output"); terminal.carriageReturn(); terminal.newLine(); }
                        if (i == 35) panel.setSize(panel.getWidth() + 12, panel.getHeight() + 3);
                        double delta = scale == 0 ? (i % 100 < 60 ? -2.37 : 1.71) : (i < 20 ? -.37 : .13);
                        panel.handleMouseWheelEvent(new MouseWheelEvent(panel, MouseWheelEvent.MOUSE_WHEEL,
                                System.currentTimeMillis(), 0, 20, 20, 20, 20, 0, false,
                                MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, (int)Math.signum(delta), delta), bar);
                        int width = panel.getWidth(), height = panel.getHeight();
                        var config = scale == 0 ? java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration() : null;
                        java.awt.image.VolatileImage actualScreen = scale == 0 ? config.createCompatibleVolatileImage(width, height, transparency) : null;
                        java.awt.image.VolatileImage expectedScreen = scale == 0 ? config.createCompatibleVolatileImage(width, height, transparency) : null;
                        var actualBuffer = scale == 0 ? null : new BufferedImage(width * scale, height * scale, type);
                        var expectedBuffer = scale == 0 ? null : new BufferedImage(width * scale, height * scale, type);
                        var a = scale == 0 ? actualScreen.createGraphics() : actualBuffer.createGraphics();
                        var e = scale == 0 ? expectedScreen.createGraphics() : expectedBuffer.createGraphics();
                        try {
                            if (scale != 0) { a.scale(scale, scale); e.scale(scale, scale); }
                            if (glass) {
                                // A real repaint may start with an opaque parent or the previous frame.
                                a.fillRect(0, 0, width, height);
                                e.fillRect(0, 0, width, height);
                            }
                            panel.paintComponent(a);
                            if (i == 5) {
                                var cache = (TerminalViewportCache) cacheField.get(panel);
                                double deviceScale = a.getTransform().getScaleX();
                                if (deviceScale != Math.rint(deviceScale)) {
                                    // Fractional device coordinates must repaint, never resample cached text.
                                    assertNull(surfaceField.get(cache));
                                    assertEquals(0, cache.blitFrames());
                                } else {
                                    if (scale == 0) assertInstanceOf(java.awt.image.VolatileImage.class, surfaceField.get(cache));
                                    assertTrue(cache.blitFrames() > 0);
                                }
                                assertEquals(glass, panel.backdropTint() != null);
                            }
                            original.invoke(panel, e);
                        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                        finally { a.dispose(); e.dispose(); }
                        var actual = scale == 0 ? actualScreen.getSnapshot() : actualBuffer;
                        var expected = scale == 0 ? expectedScreen.getSnapshot() : expectedBuffer;
                        assertArrayEquals(expected.getRGB(0, 0, expected.getWidth(), expected.getHeight(), null, 0, expected.getWidth()),
                                actual.getRGB(0, 0, actual.getWidth(), actual.getHeight(), null, 0, actual.getWidth()),
                                "frame=" + i + " scale=" + scale);
                        if (scale == 0) { actualScreen.flush(); expectedScreen.flush(); }
                    }
                    if (scale != 0) {
                        compareScrollingSelection(panel, bar, (TerminalViewportCache) cacheField.get(panel),
                                original, scale, type);
                    }
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                } finally { panel.dispose(); }
            }
        }).get(90, TimeUnit.SECONDS);
    }

    private static void compareScrollingSelection(RefreshableTerminalPanel panel, javax.swing.JScrollBar bar,
            TerminalViewportCache cache, java.lang.reflect.Method original, int scale, int type)
            throws ReflectiveOperationException {
        var model = panel.getVerticalScrollModel();
        model.setValue(0);
        model.setValue(-3);
        int rowHeight = panel.getPixelHeight() / panel.getTerminalTextBuffer().getHeight();
        int x = panel.getPixelWidth() * 4 / 5;
        int y = 6 * rowHeight + rowHeight / 2;
        // A short primary drag over trailing blank cells selects JediTerm's NUL run.
        mouse(panel, MouseEvent.MOUSE_PRESSED, x, y);
        mouse(panel, MouseEvent.MOUSE_DRAGGED, x + rowHeight, y);
        mouse(panel, MouseEvent.MOUSE_RELEASED, x + rowHeight, y);
        var selection = panel.getSelection();
        assertNotNull(selection);
        int width = panel.getWidth() * scale, height = panel.getHeight() * scale;
        var actual = new BufferedImage(width, height, type);
        var expected = new BufferedImage(width, height, type);
        // Move the selected row below the viewport and bring it back through the bottom edge.
        int[] rows = {-1, -3, -3, 3, 3, -1, 1, -1};
        for (int i = 0; i < rows.length; i++) {
            if (i == 5) {
                // A mutable endpoint must invalidate cached pixels even without a repaint signal.
                selection.getEnd().x = 3;
                assertSame(selection, panel.getSelection());
            }
            if (i == 7) {
                mouse(panel, MouseEvent.MOUSE_PRESSED, x, y);
                mouse(panel, MouseEvent.MOUSE_RELEASED, x, y);
                assertNull(panel.getSelection());
            }
            int pixels = rows[i] * rowHeight;
            long previousBlits = cache.blitFrames();
            panel.handleMouseWheelEvent(new MouseWheelEvent(panel, MouseWheelEvent.MOUSE_WHEEL,
                    0, 0, x, y, x, y, 0, false, 3, 1, pixels, pixels), bar);
            var a = actual.createGraphics();
            var e = expected.createGraphics();
            try {
                a.scale(scale, scale);
                e.scale(scale, scale);
                panel.paintComponent(a);
                original.invoke(panel, e);
            } finally { a.dispose(); e.dispose(); }
            String frame = "selection frame=" + i + " scale=" + scale;
            assertArrayEquals(expected.getRGB(0, 0, width, height, null, 0, width),
                    actual.getRGB(0, 0, width, height, null, 0, width), frame);
            if (i == 0) {
                assertNotEquals(actual.getRGB(x * scale, y * scale),
                        actual.getRGB(x * scale, (y + rowHeight) * scale), "Blank tail must be selected");
            }
            if (i != 0 && i != 5 && i != 7) {
                assertTrue(cache.blitFrames() > previousBlits, "Stable selection should reuse pixels, " + frame);
            }
        }
    }

    private static void mouse(RefreshableTerminalPanel panel, int id, int x, int y) {
        boolean drag = id == MouseEvent.MOUSE_DRAGGED;
        panel.dispatchEvent(new MouseEvent(panel, id, 0,
                id == MouseEvent.MOUSE_RELEASED ? 0 : MouseEvent.BUTTON1_DOWN_MASK,
                x, y, x, y, drag ? 0 : 1, false, drag ? MouseEvent.NOBUTTON : MouseEvent.BUTTON1));
    }
}
