package com.jlshell.ui.swing;

import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.theme.AppTheme;
import java.awt.*;
import java.util.concurrent.TimeUnit;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

class WindowsWindowCornersTest {
    @Test void normalWindowsClipOnlyTheCornersAndMaximizedWindowsFillTheScreen() {
        for (int width : new int[]{420, 1200, 1537}) {
            var outline = WindowsWindowCorners.outline(width, 381, Frame.NORMAL, false);
            assertCorners(outline, width, 381);
            assertEquals(24, outline.getArcWidth());
            assertTrue(outline.contains(5, 5), "Leave a corner resize target");
        }
        assertNull(WindowsWindowCorners.outline(1200, 800, Frame.MAXIMIZED_BOTH, false));
        assertNull(WindowsWindowCorners.outline(1200, 800, Frame.NORMAL, true));
        assertNull(WindowsWindowCorners.outline(0, 0, Frame.NORMAL, false));
    }

    private static void assertCorners(Shape outline, int width, int height) {
        assertNotNull(outline);
        assertEquals(new Rectangle(0, 0, width, height), outline.getBounds());
        for (int x : new int[]{1, width - 1}) {
            for (int y : new int[]{1, height - 1}) {
                assertFalse(outline.contains(x, y));
                assertTrue(outline.contains(x, height / 2));
                assertTrue(outline.contains(width / 2, y));
            }
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void disablingGlassRestoresOpaqueSurfaceWithoutRecreatingWindow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var frame = new JFrame("Text rendering");
            try {
                var backdrop = new TerminalBackdrop(frame);
                backdrop.prepare(true);
                frame.setSize(480, 320);
                frame.setVisible(true);
                var handle = com.sun.jna.Native.getWindowPointer(frame);
                for (int cycle = 0; cycle < 2; cycle++) {
                    backdrop.update(true, false);
                    assertEquals(WorkbenchGlass.active(frame.getRootPane()), !frame.isOpaque());
                    backdrop.update(false, false);
                    assertFalse(WorkbenchGlass.active(frame.getRootPane()));
                    assertTrue(frame.isOpaque());
                    assertEquals(handle, com.sun.jna.Native.getWindowPointer(frame));
                }
            } finally {
                frame.dispose();
            }
        });
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void glassFrameAndDialogFollowResizeMaximizeAndRestore() throws Exception {
        var device = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
        org.junit.jupiter.api.Assumptions.assumeTrue(
                device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)
                && device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT));
        JFrame frame = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            JFrame owner = new JFrame("Glass frame");
            var backdrop = new TerminalBackdrop(owner);
            backdrop.prepare(true);
            var header = new JPanel();
            WindowHeaderSupport.installDragSupport(owner, header);
            owner.add(header, BorderLayout.NORTH);
            owner.setSize(600, 400);
            owner.setVisible(true);
            backdrop.update(true, false);
            return owner;
        }).get(10, TimeUnit.SECONDS);
        try {
            awaitOutline(frame, true);
            SwingUtilities.invokeAndWait(() -> frame.setSize(710, 450));
            awaitOutline(frame, true);
            if (Toolkit.getDefaultToolkit().isFrameStateSupported(Frame.MAXIMIZED_BOTH)) {
                SwingUtilities.invokeAndWait(() -> frame.setExtendedState(Frame.MAXIMIZED_BOTH));
                awaitOutline(frame, false);
                SwingUtilities.invokeAndWait(() -> frame.setExtendedState(Frame.NORMAL));
                awaitOutline(frame, true);
            }
            JDialog dialog = SwingExecutors.supplyOnEdtAsync(() -> {
                JDialog settings = new JDialog(frame, "Settings");
                new TerminalBackdrop(settings).prepare(true);
                SwingDialogChrome.configure(settings);
                settings.setSize(420, 260);
                settings.setVisible(true);
                return settings;
            }).get(10, TimeUnit.SECONDS);
            awaitOutline(dialog, true);
        } finally {
            SwingUtilities.invokeAndWait(frame::dispose);
        }
    }

    private static void awaitOutline(Window window, boolean rounded) throws Exception {
        for (int attempt = 0; attempt < 80; attempt++) {
            if (SwingExecutors.supplyOnEdtAsync(() -> {
                Shape shape = window.getShape();
                if (!rounded) return shape == null;
                if (shape == null || !shape.getBounds().getSize().equals(window.getSize())) return false;
                assertCorners(shape, window.getWidth(), window.getHeight());
                return true;
            }).get(3, TimeUnit.SECONDS)) return;
            Thread.sleep(25);
        }
        fail("Window did not reach expected rounded state: " + rounded);
    }
}
