package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.SystemInfo;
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
    @Test void win10DetectsRemoteSoftwareAndVirtualDisplaysWithoutChangingLocalAcceleratedDesktops() {
        java.util.function.Supplier<String> unused = () -> fail("No registry lookup needed");
        assertEquals(WindowsFrameMode.REMOTE_SESSION, WindowsFrameMode.select(true, true, true, unused));
        assertEquals(WindowsFrameMode.SOFTWARE_RENDERING, WindowsFrameMode.select(false, false, true, unused));
        assertEquals(WindowsFrameMode.LIMITED_DESKTOP, WindowsFrameMode.select(false, true, false, unused));
        for (String guest : List.of("VMware Virtual Platform", "VirtualBox", "Microsoft Corporation Virtual Machine",
                "KVM", "Parallels", "QEMU Standard PC")) {
            assertEquals(WindowsFrameMode.VIRTUAL_MACHINE, WindowsFrameMode.select(false, true, true, () -> guest));
        }
        assertEquals(WindowsFrameMode.STANDARD, WindowsFrameMode.select(false, true, true, () -> "Microsoft Corporation Surface"));
        assertEquals(WindowsFrameMode.STANDARD, WindowsFrameMode.select(false, true, true, () -> ""));
    }

    @Test
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void solidFrameKeepsOneCaptionAndFourResizeEdgesAfterMenuAndThemeChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var frame = new JFrame("Solid frame");
            try {
                var root = frame.getRootPane();
                root.putClientProperty(com.formdev.flatlaf.FlatClientProperties.FULL_WINDOW_CONTENT, true);
                WindowHeaderSupport.installSolidFrame(frame);
                var header = new JPanel(new BorderLayout());
                var menu = new JButton("View");
                header.add(menu, BorderLayout.WEST);
                header.add(WindowHeaderSupport.buttonsPlaceholder("win", 12), BorderLayout.EAST);
                frame.add(header, BorderLayout.NORTH);
                frame.setSize(600, 350);
                frame.setVisible(true);
                var popup = new JPopupMenu();
                popup.add("Sidebar");
                popup.setLightWeightPopupEnabled(false);
                popup.show(menu, 0, menu.getHeight());
                popup.setVisible(false);
                checkSolidFrame(frame, JRootPane.FRAME);
                SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
                SwingTheme.update(frame);
                frame.setSize(660, 380);
                frame.validate();
                checkSolidFrame(frame, JRootPane.FRAME);
                var dialog = new JDialog(frame, "Settings");
                var blocker = new JPanel();
                dialog.setGlassPane(blocker);
                WindowHeaderSupport.installSolidFrame(dialog);
                WindowHeaderSupport.installSolidFrame(dialog);
                dialog.setSize(360, 220);
                dialog.setVisible(true);
                checkSolidFrame(dialog, JRootPane.PLAIN_DIALOG);
                assertSame(blocker, dialog.getGlassPane());
            } finally {
                frame.dispose();
            }
        });
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void integratedDialogHasOneTitleAndOneCloseButtonAfterThemeChange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var dialog = new JDialog((Frame) null, "Preferences");
            try {
                WindowHeaderSupport.installSolidFrame(dialog);
                var header = SwingDialogChrome.configure(dialog);
                dialog.setSize(480, 320);
                dialog.setVisible(true);
                for (var theme : new AppTheme[]{AppTheme.DARK, AppTheme.LIGHT}) {
                    SwingTheme.install(theme, "#3574f0", null, 13);
                    SwingTheme.update(dialog);
                    dialog.validate();
                    assertTrue(Arrays.stream(header.getComponents()).anyMatch(c -> c instanceof JLabel label
                            && label.isShowing() && dialog.getTitle().equals(label.getText())));
                    var pane = Arrays.stream(dialog.getLayeredPane().getComponents())
                            .filter(com.formdev.flatlaf.ui.FlatTitlePane.class::isInstance)
                            .map(Container.class::cast).findFirst().orElseThrow();
                    assertEquals(1, visibleButtons(pane));
                    assertFalse(Arrays.stream(pane.getComponents()).anyMatch(c -> c instanceof JLabel && c.isShowing()));
                }
            } finally {
                dialog.dispose();
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            }
        });
    }

    private static void checkSolidFrame(Window window, int style) {
        assertTrue(window.isOpaque());
        assertTrue(window instanceof Frame frame ? frame.isUndecorated() : ((Dialog) window).isUndecorated());
        assertEquals(new Insets(0, 0, 0, 0), window.getInsets(), "Unexpected system caption or border");
        var root = ((RootPaneContainer) window).getRootPane();
        assertEquals(style, root.getWindowDecorationStyle());
        assertEquals(new Insets(1, 1, 1, 1), root.getInsets());
        assertFalse(WorkbenchGlass.active(root));
        assertNull(root.getClientProperty(WindowsWorkbenchLayers.class));
        if (SystemInfo.isWindows_10_orLater) assertNotNull(root.getClientProperty(WindowsWindowCorners.class));
        else {
            assertNull(root.getClientProperty(WindowsWindowCorners.class));
            assertNull(window.getShape());
        }
        var children = root.getLayeredPane().getComponents();
        var captions = Arrays.stream(children).filter(com.formdev.flatlaf.ui.FlatTitlePane.class::isInstance).toList();
        assertEquals(1, captions.size());
        assertEquals(style == JRootPane.FRAME ? 3 : 1, visibleButtons((Container) captions.getFirst()));
        assertEquals(4, Arrays.stream(children)
                .filter(c -> c.getClass().getEnclosingClass() == com.formdev.flatlaf.ui.FlatWindowResizer.class).count());
    }

    private static long visibleButtons(Container parent) {
        long count = 0;
        for (Component c : parent.getComponents()) {
            if (c instanceof JButton && c.isShowing() && c.getWidth() > 0 && c.getHeight() > 0) count++;
            else if (c instanceof Container child) count += visibleButtons(child);
        }
        return count;
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void solidWindowsKeepNativeCornersExceptWhenMaximizedOrFullScreen() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(SystemInfo.isWindows_10_orLater);
        var frame = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var owner = new JFrame("Solid frame");
            WindowHeaderSupport.installSolidFrame(owner);
            owner.setSize(601, 357);
            owner.setVisible(true);
            return owner;
        }).get(10, TimeUnit.SECONDS);
        var device = frame.getGraphicsConfiguration().getDevice();
        try {
            awaitNativeOutline(frame, true);
            SwingUtilities.invokeAndWait(() -> frame.setSize(713, 451));
            awaitNativeOutline(frame, true);
            if (Toolkit.getDefaultToolkit().isFrameStateSupported(Frame.MAXIMIZED_BOTH)) {
                SwingUtilities.invokeAndWait(() -> frame.setExtendedState(Frame.MAXIMIZED_BOTH));
                awaitNativeOutline(frame, false);
                SwingUtilities.invokeAndWait(() -> frame.setExtendedState(Frame.NORMAL));
                awaitNativeOutline(frame, true);
            }
            if (device.getFullScreenWindow() == null) {
                SwingUtilities.invokeAndWait(() -> device.setFullScreenWindow(frame));
                awaitNativeOutline(frame, false);
                SwingUtilities.invokeAndWait(() -> device.setFullScreenWindow(null));
                awaitNativeOutline(frame, true);
            }
            var dialog = SwingExecutors.supplyOnEdtAsync(() -> {
                var settings = new JDialog(frame, "Settings");
                WindowHeaderSupport.installSolidFrame(settings);
                settings.setSize(423, 267);
                settings.setVisible(true);
                return settings;
            }).get(10, TimeUnit.SECONDS);
            awaitNativeOutline(dialog, true);
            SwingUtilities.invokeAndWait(() -> dialog.setSize(393, 241));
            awaitNativeOutline(dialog, true);
            if (!SystemInfo.isWindows_11_orLater) {
                // A decorated JOptionPane on Windows 11 may receive DWM corners without an HWND region.
                var message = SwingExecutors.supplyOnEdtAsync(() -> {
                    var child = new JOptionPane("Nested dialog").createDialog(dialog, "Notice");
                    child.setModal(false);
                    child.setVisible(true);
                    return child;
                }).get(10, TimeUnit.SECONDS);
                awaitNativeOutline(message, true);
            }
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (device.getFullScreenWindow() == frame) device.setFullScreenWindow(null);
                frame.dispose();
            });
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void firstGlassPaintAfterResizeIncludesTheWholeWindowDespitePendingChildRepaint() throws Exception {
        var device = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
        org.junit.jupiter.api.Assumptions.assumeTrue(
                device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT));
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var frame = new JFrame() {
                Rectangle painted;
                @Override public void paint(Graphics g) {
                    super.paint(g);
                    var clip = g.getClipBounds();
                    var bounds = getRootPane().getBounds();
                    painted = clip == null ? bounds : clip.intersection(bounds);
                }
            };
            try {
                frame.setUndecorated(true);
                frame.setBackground(new Color(0, true));
                var header = new JPanel();
                var content = new JPanel();
                frame.add(header, BorderLayout.NORTH);
                frame.add(content);
                var root = frame.getRootPane();
                new WindowsWorkbenchLayers(frame, header, null);
                var resizer = new WindowsFrameResizer(root);
                frame.setSize(520, 360);
                frame.setVisible(true);
                var paints = RepaintManager.currentManager(root);
                paints.paintDirtyRegions();
                for (int width : new int[]{623, 495}) {
                    frame.painted = null;
                    // A terminal or plugin can queue a tiny update just before the drag.
                    // Flush that batch before AWT delivers COMPONENT_RESIZED or WM_PAINT.
                    content.repaint(4, 5, 12, 9);
                    resizer.setWindowBounds(new Rectangle(frame.getX(), frame.getY(), width, width - 150));
                    paints.paintDirtyRegions();
                    assertEquals(new Rectangle(frame.getSize()), frame.painted);
                }
                resizer.endResizing();
            } finally {
                frame.dispose();
            }
        });
    }

    @Test void bodyOverlapsOpaqueBarsButLeavesTheCornersClearWhenTheStatusIsHidden() {
        var bounds = new Rectangle(-1024, 21, 920, 630);
        assertEquals(new Rectangle(-1023, 53, 918, 577), WindowsWorkbenchLayers.body(bounds, 34, 23, true));
        assertEquals(new Rectangle(-1023, 53, 918, 590), WindowsWorkbenchLayers.body(bounds, 34, 0, true));
        assertEquals(new Rectangle(-1024, 53, 920, 598), WindowsWorkbenchLayers.body(bounds, 34, 0, false));
        assertEquals(new Rectangle(-1024, 53, 920, 570), WindowsWorkbenchLayers.body(bounds, 34, 30, false));
        assertEquals(bounds, WindowsWorkbenchLayers.body(bounds, 0, 0, false));
    }

    @Test void materialCoversEveryBodyRowWhenTheWindowMovesByOneDevicePixel() {
        for (double scale : new double[]{1, 1.25, 1.5, 1.75, 2}) {
            for (int y = -12; y <= 12; y++) {
                for (int height = 480; height <= 487; height++) {
                    var frame = new Rectangle(0, (int) Math.round(y / scale), 922, height);
                    var material = WindowsWorkbenchLayers.body(frame, 34, 24, true);
                    // Account for the peer rounding its position and size separately.
                    double latestTop = Math.ceil(material.y * scale);
                    double earliestBottom = Math.floor(material.y * scale) + Math.floor(material.height * scale);
                    assertTrue(latestTop <= y + Math.floor(34 * scale), "Exposed row below the title bar");
                    assertTrue(earliestBottom >= y + Math.ceil((height - 24) * scale), "Exposed row above the status bar");
                }
            }
        }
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
        org.junit.jupiter.api.Assumptions.assumeFalse(WindowsFrameMode.useSolidFrame(), "Solid compatibility frame");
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
    void glassDialogsKeepTheirNativeCornersAndLayersWhenBroughtForward() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(!WindowsFrameMode.useSolidFrame() && WindowsWindowBackdrop.allowed());
        var robot = new Robot();
        var owner = new JFrame("Owner");
        try {
            var dialog = SwingExecutors.supplyOnEdtAsync(() -> {
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
                WorkbenchGlass.setTransparency(owner.getRootPane(), 16);
                owner.getRootPane().putClientProperty(
                        com.jlshell.terminal.support.RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                owner.setSize(680, 440);
                owner.setLocationRelativeTo(null);
                owner.setVisible(true);
                var form = new SwingModalDialog(owner, "Notification");
                var blocker = new JPanel();
                form.setGlassPane(blocker);
                SwingDialogChrome.configureForm(form);
                assertSame(blocker, form.getGlassPane());
                form.setSize(460, 210);
                form.setLocationRelativeTo(owner);
                form.setVisible(true);
                return form;
            }).get(5, TimeUnit.SECONDS);
            robot.waitForIdle();
            awaitOutline(dialog, true);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(WorkbenchGlass.active(dialog.getRootPane()));
                dialog.setSize(513, 259);
            });
            awaitOutline(dialog, true);
            SwingUtilities.invokeAndWait(dialog::toFront);
            robot.waitForIdle();
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(owner.isEnabled());
                assertTrue(nativeOutlineMatches(dialog));
                checkDialogLayers(dialog);
                dialog.dispose();
                assertTrue(owner.isEnabled());
            });
            robot.waitForIdle();
            SwingUtilities.invokeAndWait(() -> assertFalse(Arrays.stream(owner.getOwnedWindows())
                    .anyMatch(w -> w.isDisplayable() && w.getName().startsWith("dialog."))));
        } finally {
            SwingUtilities.invokeAndWait(owner::dispose);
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
                // Robot sees the composed desktop. Keep both test windows above unrelated apps.
                background.setAlwaysOnTop(true);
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
                workbench.frame().setAlwaysOnTop(true);
                workbench.setChromeTransparency(16);
                workbench.show();
                workbench.applyTerminalBackdrop(TerminalColorScheme.light().withOpacity(.85));
            });
            JFrame frame = view.get().frame();
            robot.delay(550);
            robot.waitForIdle();
            if (WindowsFrameMode.useSolidFrame()) awaitNativeOutline(frame, true);
            else awaitOutline(frame, true);
            var shot = robot.createScreenCapture(background.getBounds());
            if ("true".equals(System.getenv("GITHUB_ACTIONS"))) {
                var folder = Files.createDirectories(Path.of("target/ui-smoke"));
                ImageIO.write(shot, "png", folder.resolve("windows-workbench-frame.png").toFile());
            }
            int left = frame.getX() - background.getX();
            if (WindowsFrameMode.useSolidFrame()) {
                SwingUtilities.invokeAndWait(() -> checkSolidFrame(frame, JRootPane.FRAME));
                assertTrue(new Color(shot.getRGB(left, shot.getHeight() / 2)).getRed() < 218, "missing left border");
                assertFalse(Arrays.stream(Window.getWindows()).anyMatch(w -> w.isShowing()
                        && ("workbench.material".equals(w.getName()) || "workbench.shadow".equals(w.getName()))));
                return;
            }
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
                WindowsWorkbenchLayers.resizing(frame.getRootPane(), true);
                frame.setBounds(frame.getX() + 13, frame.getY() + 17, frame.getWidth() - 47, frame.getHeight() - 53);
            });
            robot.waitForIdle();
            if (allowed) {
                SwingUtilities.invokeAndWait(() -> {
                    assertTrue(WindowsWorkbenchLayers.resizing(frame.getRootPane()));
                    assertTrue(nativeOutlineMatches(frame));
                    assertFalse(Arrays.stream(Window.getWindows()).anyMatch(w ->
                            w.isShowing() && "workbench.shadow".equals(w.getName())));
                    assertTrue(Arrays.stream(Window.getWindows()).anyMatch(w -> w.isShowing()
                            && "workbench.material".equals(w.getName()) && w.getWidth() == frame.getWidth() - 2));
                    WindowsWorkbenchLayers.resizing(frame.getRootPane(), false);
                });
                robot.waitForIdle();
                awaitOutline(frame, true);
            }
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

    private static void checkDialogLayers(JDialog dialog) {
        assertTrue(WorkbenchGlass.active(dialog.getRootPane()));
        Window above = dialog;
        for (String name : List.of("dialog.material", "dialog.shadow")) {
            Window layer = Arrays.stream(dialog.getOwner().getOwnedWindows())
                    .filter(w -> name.equals(w.getName()) && w.isShowing()).findFirst().orElseThrow();
            checkPassiveLayer(layer, above);
            if (above == dialog) {
                assertEquals(WindowsWorkbenchLayers.body(dialog.getBounds(), 34, 0, true), layer.getBounds());
            } else assertTrue(layer.getBounds().contains(dialog.getBounds()));
            above = layer;
        }
    }

    private static Window checkWorkbenchLayers(JFrame frame) {
        Window above = frame;
        Window material = null;
        for (String name : List.of("workbench.material", "workbench.shadow")) {
            Window layer = Arrays.stream(Window.getWindows())
                    .filter(w -> name.equals(w.getName()) && w.isShowing()).findFirst().orElseThrow();
            checkPassiveLayer(layer, above);
            if (above == frame) {
                material = layer;
                assertEquals(frame.getX() + 1, layer.getX());
                assertEquals(frame.getWidth() - 2, layer.getWidth());
                assertTrue(layer.getY() >= frame.getY() + WindowsWindowCorners.RADIUS);
                assertTrue(layer.getY() < frame.getY() + 34);
                assertTrue(layer.getY() + layer.getHeight() <= frame.getY() + frame.getHeight() - 16);
            } else assertTrue(layer.getBounds().contains(frame.getBounds()));
            above = layer;
        }
        return material;
    }

    private static void checkPassiveLayer(Window layer, Window above) {
        assertFalse(layer.isFocusableWindow());
        HWND handle = new HWND(Native.getWindowPointer(layer));
        int style = User32.INSTANCE.GetWindowLong(handle, User32.GWL_EXSTYLE);
        assertNotEquals(0, style & User32.WS_EX_TRANSPARENT);
        assertNotEquals(0, style & User32.WS_EX_LAYERED);
        assertEquals(new HWND(Native.getWindowPointer(above)),
                User32.INSTANCE.GetWindow(handle, new DWORD(User32.GW_HWNDPREV)));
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
                background.setSize(680, 400);
                background.setLocationRelativeTo(null);
                background.setAlwaysOnTop(true);
                background.setVisible(true);
            });
            robot.waitForIdle();
            var area = new Rectangle(background.getX() + 60, background.getY() + 50, 560, 300);
            int before = stripeContrast(robot.createScreenCapture(area));
            // The EDT can be idle before DWM has presented the first frame.
            for (int attempt = 0; before <= 180 && attempt < 10; attempt++) {
                robot.delay(50);
                before = stripeContrast(robot.createScreenCapture(area));
            }
            assertTrue(before > 180, "Background stripes must be visible");
            SwingUtilities.invokeAndWait(() -> {
                var backdrop = new TerminalBackdrop(frame);
                frame.getRootPane().putClientProperty(com.formdev.flatlaf.FlatClientProperties.FULL_WINDOW_CONTENT, true);
                backdrop.prepare(true);
                WorkbenchGlass.setTransparency(frame.getRootPane(), 70);
                frame.setContentPane(new JPanel(new BorderLayout()) {
                    @Override protected void paintComponent(Graphics g) {
                        WorkbenchGlass.paintFrame(this, g, false);
                    }
                });
                JPanel header = new JPanel(), status = new JPanel();
                header.setPreferredSize(new Dimension(0, 34));
                status.setPreferredSize(new Dimension(0, 23));
                frame.add(header, BorderLayout.NORTH);
                frame.add(status, BorderLayout.SOUTH);
                backdrop.setWindowBars(header, status);
                WindowsWorkbenchBorder.install(frame);
                frame.setBounds(area);
                frame.setAlwaysOnTop(true);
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
            var material = SwingExecutors.supplyOnEdtAsync(() -> {
                assertInstanceOf(WindowsWorkbenchBorder.class, frame.getGlassPane());
                return checkWorkbenchLayers(frame);
            }).get(5, TimeUnit.SECONDS);

            // The dialogs occupy only the right half. Sample the exposed workbench on the left.
            var form = showModal(frame, area, 0);
            settleGlass(robot);
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(frame.isEnabled());
                checkDialogLayers(form);
                // Simulate Windows dropping the owner's material while its child is active.
                material.setVisible(false);
            });
            assertModalBacking(robot, area);
            SwingUtilities.invokeAndWait(() -> assertFalse(material.isShowing()));

            var nested = showModal(form, area, 20);
            settleGlass(robot);
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(frame.isEnabled());
                assertFalse(form.isEnabled());
                checkDialogLayers(nested);
            });
            assertModalBacking(robot, area);
            SwingUtilities.invokeAndWait(nested::dispose);
            settleGlass(robot);
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(frame.isEnabled());
                assertTrue(form.isEnabled());
                checkDialogLayers(form);
            });
            assertModalBacking(robot, area);

            SwingUtilities.invokeAndWait(form::dispose);
            settleGlass(robot);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(frame.isEnabled());
                assertTrue(WorkbenchGlass.active(frame.getRootPane()));
                checkWorkbenchLayers(frame);
            });
            var restored = robot.createScreenCapture(area);
            assertTrue(stripeContrast(restored) < before / 3, "Desktop detail remained sharp after closing dialogs");
            assertTrue(new Color(restored.getRGB(restored.getWidth() - 65, y)).getRed()
                    - new Color(restored.getRGB(65, y)).getRed() > 10, "The modal backing should have cleared");
        } finally {
            SwingUtilities.invokeAndWait(() -> { frame.dispose(); background.dispose(); });
        }
    }

    private static SwingModalDialog showModal(Window owner, Rectangle area, int inset) throws Exception {
        return SwingExecutors.supplyOnEdtAsync(() -> {
            var dialog = new SwingModalDialog(owner, "Test");
            SwingDialogChrome.configureForm(dialog);
            dialog.setBounds(area.x + area.width / 2 + inset, area.y + 40 + inset,
                    area.width / 2 - 10 - inset, area.height - 80 - inset);
            dialog.setVisible(true);
            return dialog;
        }).get(5, TimeUnit.SECONDS);
    }

    private static void settleGlass(Robot robot) {
        robot.waitForIdle();
        robot.delay(400); // Wait for the 120 ms rebind and DWM presentation.
        robot.waitForIdle();
    }

    private static void assertModalBacking(Robot robot, Rectangle area) throws Exception {
        robot.waitForIdle();
        robot.delay(100);
        var shot = robot.createScreenCapture(area);
        assertTrue(stripeContrast(shot) < 10, "Sharp desktop pixels leaked through the disabled workbench");
        int frameRed = SwingExecutors.supplyOnEdtAsync(() -> SwingTheme.color("frame").getRed())
                .get(3, TimeUnit.SECONDS);
        int actual = new Color(shot.getRGB(65, shot.getHeight() / 2)).getRed();
        assertTrue(Math.abs(frameRed - actual) < 12, "The fallback should use the light workbench color");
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
        return nativeOutlineMatches(window, true);
    }

    private static boolean nativeOutlineMatches(Window window, boolean rounded) {
        var hwnd = new HWND(Native.getWindowPointer(window));
        var rect = new RECT();
        assertTrue(User32.INSTANCE.GetWindowRect(hwnd, rect));
        int width = rect.right - rect.left, height = rect.bottom - rect.top;
        var region = GDI32.INSTANCE.CreateRectRgn(0, 0, 0, 0);
        try {
            if (Native.load("user32", RegionReader.class).GetWindowRgn(hwnd, region) == 0) return !rounded;
            var gdi = Native.load("gdi32", RegionBounds.class);
            var bounds = new RECT();
            gdi.GetRgnBox(region, bounds);
            if (bounds.left != 0 || bounds.top != 0 || bounds.right != width || bounds.bottom != height) return false;
            if (!gdi.PtInRegion(region, 0, height / 2) || !gdi.PtInRegion(region, width - 1, height / 2)
                    || !gdi.PtInRegion(region, width / 2, 0) || !gdi.PtInRegion(region, width / 2, height - 1)) return false;
            for (int x : new int[]{0, width - 1}) {
                for (int y : new int[]{0, height - 1}) {
                    if (gdi.PtInRegion(region, x, y) == rounded) return false;
                }
            }
            return true;
        } finally {
            GDI32.INSTANCE.DeleteObject(region);
        }
    }

    // A solid window can use a native clip without setting AWT's logical shape.
    private static void awaitNativeOutline(Window window, boolean rounded) throws Exception {
        for (int attempt = 0; attempt < 80; attempt++) {
            if (SwingExecutors.supplyOnEdtAsync(() -> nativeOutlineMatches(window, rounded))
                    .get(3, TimeUnit.SECONDS)) return;
            Thread.sleep(25);
        }
        fail("HWND did not reach expected rounded state: " + rounded);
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
