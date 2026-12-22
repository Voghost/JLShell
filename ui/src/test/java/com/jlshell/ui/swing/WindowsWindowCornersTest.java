package com.jlshell.ui.swing;

import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.theme.AppTheme;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.win32.StdCallLibrary;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

class WindowsWindowCornersTest {
    @Test void bodyStopsInsideBothBarsAndLeavesRoomForCornersWhenTheStatusIsHidden() {
        var bounds = new Rectangle(-1024, 21, 920, 630);
        assertEquals(new Rectangle(-1023, 55, 918, 573), WindowsWorkbenchLayers.body(bounds, 34, 23, true));
        assertEquals(new Rectangle(-1023, 55, 918, 588), WindowsWorkbenchLayers.body(bounds, 34, 0, true));
        assertEquals(new Rectangle(-1024, 55, 920, 596), WindowsWorkbenchLayers.body(bounds, 34, 0, false));
        assertEquals(new Rectangle(-1024, 55, 920, 566), WindowsWorkbenchLayers.body(bounds, 34, 30, false));
    }

    @Test void normalWindowsClipOnlyTheCornersAndMaximizedWindowsFillTheScreen() {
        for (int width : new int[]{420, 1200, 1537}) {
            var outline = WindowsWindowCorners.outline(width, 381, Frame.NORMAL, false);
            assertCorners(outline, width, 381);
            assertEquals(16, outline.getArcWidth());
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
    void opaqueCornersReturnAfterDisablingGlass() throws Exception {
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
            backdrop.update(false, false);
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
                settings.setUndecorated(true);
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

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void workbenchKeepsItsBorderAndStacksOnlyPassiveLayersBelowTheBody() throws Exception {
        var robot = new Robot();
        var background = new JFrame();
        var view = new java.util.concurrent.atomic.AtomicReference<SwingWorkbench>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
                background.setUndecorated(true);
                background.getContentPane().setBackground(Color.WHITE);
                var screen = background.getGraphicsConfiguration().getBounds();
                background.setSize(Math.min(1240, screen.width - 50), Math.min(800, screen.height - 90));
                background.setLocationRelativeTo(null);
                background.setVisible(true);
                var bundle = ResourceBundle.getBundle("i18n/messages", Locale.CHINA);
                var texts = new HashMap<String, String>();
                bundle.keySet().forEach(key -> texts.put(key, bundle.getString(key)));
                Runnable noop = () -> {};
                var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                        profile -> {}, items -> {}, project -> {}, collapsed -> {}, tab -> {}, (tab, index) -> {},
                        (items, parent) -> {}, (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
                var workbench = new SwingWorkbench(actions, texts, true);
                view.set(workbench);
                Rectangle inner = background.getBounds();
                inner.grow(-32, -32);
                workbench.frame().setBounds(inner);
                workbench.setChromeTransparency(16);
                workbench.show();
                workbench.applyTerminalBackdrop(TerminalColorScheme.light().withOpacity(.85));
            });
            JFrame frame = view.get().frame();
            robot.delay(550);
            robot.waitForIdle();
            awaitOutline(frame, true);
            var shot = robot.createScreenCapture(background.getBounds());
            if ("true".equals(System.getenv("GITHUB_ACTIONS"))) {
                var folder = Files.createDirectories(Path.of("target/ui-smoke"));
                ImageIO.write(shot, "png", folder.resolve("windows-workbench-frame.png").toFile());
            }
            int left = frame.getX() - background.getX();
            assertTrue(new Color(shot.getRGB(left - 4, shot.getHeight() / 2)).getRed() < 250, "missing outer shadow");
            assertTrue(new Color(shot.getRGB(left, shot.getHeight() / 2)).getRed() < 218, "missing left border");
            boolean allowed = WindowsWindowBackdrop.allowed();
            SwingUtilities.invokeAndWait(() -> {
                if (!allowed) {
                    assertTrue(frame.isOpaque());
                    assertFalse(WorkbenchGlass.active(frame.getRootPane()));
                    return;
                }
                assertTrue(WorkbenchGlass.active(frame.getRootPane()));
                checkWorkbenchLayers(frame);
                frame.setBounds(frame.getX() + 13, frame.getY() + 17, frame.getWidth() - 47, frame.getHeight() - 53);
            });
            robot.waitForIdle();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(allowed, WorkbenchGlass.active(frame.getRootPane()), "unexpected backdrop state after resize");
                if (allowed) checkWorkbenchLayers(frame);
                frame.setVisible(false);
            });
            robot.waitForIdle();
            SwingUtilities.invokeAndWait(() -> assertFalse(Arrays.stream(Window.getWindows()).anyMatch(w ->
                    w.isVisible() && ("workbench.material".equals(w.getName()) || "workbench.shadow".equals(w.getName())))));
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (view.get() != null) view.get().close();
                background.dispose();
            });
        }
    }

    private static void checkWorkbenchLayers(JFrame frame) {
        Window above = frame;
        for (String name : List.of("workbench.material", "workbench.shadow")) {
            Window layer = Arrays.stream(Window.getWindows())
                    .filter(w -> name.equals(w.getName()) && w.isShowing()).findFirst().orElseThrow();
            assertFalse(layer.isFocusableWindow());
            HWND handle = new HWND(Native.getWindowPointer(layer));
            int style = User32.INSTANCE.GetWindowLong(handle, User32.GWL_EXSTYLE);
            assertNotEquals(0, style & User32.WS_EX_TRANSPARENT);
            assertNotEquals(0, style & User32.WS_EX_LAYERED);
            assertEquals(new HWND(Native.getWindowPointer(above)),
                    User32.INSTANCE.GetWindow(handle, new DWORD(User32.GW_HWNDPREV)));
            if (above == frame) {
                assertEquals(frame.getX() + 1, layer.getX());
                assertEquals(frame.getWidth() - 2, layer.getWidth());
                assertTrue(layer.getY() >= frame.getY() + 34);
                assertTrue(layer.getY() + layer.getHeight() <= frame.getY() + frame.getHeight() - 16);
            } else assertTrue(layer.getBounds().contains(frame.getBounds()));
            above = layer;
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void glassSoftensDesktopDetailOnScreen() throws Exception {
        var robot = new Robot();
        var background = new JFrame();
        var frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
                background.setUndecorated(true);
                background.setContentPane(new JPanel() {
                    @Override protected void paintComponent(Graphics graphics) {
                        graphics.setColor(Color.BLACK);
                        graphics.fillRect(0, 0, getWidth(), getHeight());
                        graphics.setColor(Color.WHITE);
                        for (int x = 0; x < getWidth() / 2; x += 8) graphics.fillRect(x, 0, 4, getHeight());
                        graphics.fillRect(getWidth() / 2, 0, getWidth(), getHeight());
                    }
                });
                background.setSize(480, 340);
                background.setLocationRelativeTo(null);
                background.setVisible(true);
            });
            robot.waitForIdle();
            var area = new Rectangle(background.getX() + 60, background.getY() + 50, 360, 240);
            int before = stripeContrast(robot.createScreenCapture(area));
            assertTrue(before > 180, "Background stripes must be visible");
            SwingUtilities.invokeAndWait(() -> {
                var backdrop = new TerminalBackdrop(frame);
                backdrop.prepare(true);
                JPanel header = new JPanel(), status = new JPanel();
                header.setPreferredSize(new Dimension(0, 34));
                status.setPreferredSize(new Dimension(0, 23));
                frame.add(header, BorderLayout.NORTH);
                frame.add(status, BorderLayout.SOUTH);
                backdrop.setWindowBars(header, status);
                frame.setBounds(area);
                frame.setVisible(true);
                frame.toFront();
                backdrop.update(true, true);
            });
            robot.waitForIdle();
            robot.delay(600);
            org.junit.jupiter.api.Assumptions.assumeTrue(SwingExecutors.supplyOnEdtAsync(
                    () -> WorkbenchGlass.active(frame.getRootPane())).get(3, TimeUnit.SECONDS),
                    "Windows transparency disabled");
            awaitOutline(frame, true);
            var image = robot.createScreenCapture(area);
            int after = stripeContrast(image);
            int y = image.getHeight() / 2;
            int bright = new Color(image.getRGB(image.getWidth() - 65, y)).getRed();
            int striped = new Color(image.getRGB(65, y)).getRed();
            assertTrue(after < before / 3, "Desktop detail remained sharp: " + before + " -> " + after);
            // Windows may render acrylic as a solid tint in remote sessions.
            org.junit.jupiter.api.Assumptions.assumeTrue(bright - striped > 10,
                    "The compositor returned a solid tint instead of sampling the background");
        } finally {
            SwingUtilities.invokeAndWait(() -> { frame.dispose(); background.dispose(); });
        }
    }

    private static int stripeContrast(java.awt.image.BufferedImage image) {
        int y = image.getHeight() / 2;
        int low = 255, high = 0;
        for (int x = 40; x < image.getWidth() / 2 - 40; x++) {
            int red = new Color(image.getRGB(x, y)).getRed();
            low = Math.min(low, red);
            high = Math.max(high, red);
        }
        return high - low;
    }

    interface RegionReader extends StdCallLibrary {
        int GetWindowRgn(HWND hwnd, HRGN region);
    }

    interface RegionBounds extends StdCallLibrary {
        int GetRgnBox(HRGN region, RECT bounds);
        boolean PtInRegion(HRGN region, int x, int y);
    }

    private static boolean nativeOutlineMatches(Window window) {
        var hwnd = new HWND(Native.getWindowPointer(window));
        var rect = new RECT();
        assertTrue(User32.INSTANCE.GetWindowRect(hwnd, rect));
        int width = rect.right - rect.left, height = rect.bottom - rect.top;
        var region = GDI32.INSTANCE.CreateRectRgn(0, 0, 0, 0);
        try {
            if (Native.load("user32", RegionReader.class).GetWindowRgn(hwnd, region) == 0) return false;
            var gdi = Native.load("gdi32", RegionBounds.class);
            var bounds = new RECT();
            gdi.GetRgnBox(region, bounds);
            if (bounds.left != 0 || bounds.top != 0 || bounds.right != width || bounds.bottom != height) return false;
            for (int x : new int[]{0, width - 1}) {
                for (int y : new int[]{0, height - 1}) {
                    if (gdi.PtInRegion(region, x, y)) return false;
                }
            }
            return true;
        } finally {
            GDI32.INSTANCE.DeleteObject(region);
        }
    }

    private static void awaitOutline(Window window, boolean rounded) throws Exception {
        for (int attempt = 0; attempt < 80; attempt++) {
            if (SwingExecutors.supplyOnEdtAsync(() -> {
                Shape shape = window.getShape();
                if (!rounded) return shape == null;
                if (shape == null || !shape.getBounds().getSize().equals(window.getSize())) return false;
                assertCorners(shape, window.getWidth(), window.getHeight());
                return nativeOutlineMatches(window);
            }).get(3, TimeUnit.SECONDS)) return;
            Thread.sleep(25);
        }
        fail("Window did not reach expected rounded state: " + rounded);
    }
}
