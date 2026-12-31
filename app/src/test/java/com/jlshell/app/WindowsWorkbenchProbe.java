package com.jlshell.app;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.SwingTheme;
import com.jlshell.ui.swing.SwingWorkbench;
import com.jlshell.ui.theme.AccentColor;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.theme.GlassStyle;
import com.jlshell.ui.theme.ThemeService;
import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.RECT;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinUser.WINDOWPLACEMENT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;

import static com.sun.jna.platform.win32.WinUser.*;

/** Windows 交互桌面专用。参数为输出目录、solid 或 glass、循环次数或 --snap。 */
public final class WindowsWorkbenchProbe {
    private static final String SAMPLE = "开发节点 192.0.2.10";
    private final Path output;
    private final boolean glass;
    private final Rectangle workArea;
    private final Frame background;
    private final SwingWorkbench view;
    private final JFrame frame;
    private final JTree tree;
    private final Component headerMenus;
    private final HWND foreground, backing;
    private String initialMode;
    private boolean failed;
    private boolean glassUnavailable;

    public static void main(String[] args) {
        try {
            if (!System.getProperty("os.name").startsWith("Windows") || GraphicsEnvironment.isHeadless())
                throw new IllegalStateException("An interactive Windows desktop is required");
            String mode = args.length > 1 ? args[1] : "solid";
            boolean snap = args.length == 3 && args[2].equals("--snap");
            int cycles = args.length > 2 && !snap ? Integer.parseInt(args[2]) : 3;
            if (args.length < 1 || args.length > 3 || !Set.of("solid", "glass").contains(mode)
                    || cycles < 1 || cycles > 30)
                throw new IllegalArgumentException("WindowsWorkbenchProbe <output> [solid|glass] [1..30|--snap]");
            Path output = Files.createDirectories(Path.of(args[0]).toAbsolutePath());
            // The report directory is archived. Keep even synthetic user data outside it.
            System.setProperty("user.home", Files.createTempDirectory("jlshell-probe-home-").toString());
            System.setProperty("jlshell.ui.preview", "true");
            long start = System.nanoTime();
            var probe = edt(() -> new WindowsWorkbenchProbe(output, mode.equals("glass")));
            try {
                probe.view.firstPaint().get(15, TimeUnit.SECONDS);
                log("requested=%s os=%s java=%s workbenchFirstPaintMs=%.1f",
                        mode, System.getProperty("os.name"), Runtime.version(), elapsed(start));
                if (snap) probe.checkSnap();
                else probe.run(cycles);
            } finally {
                edt(() -> { probe.view.close(); probe.background.dispose(); return null; });
            }
            if (probe.glassUnavailable) {
                log("result=INCOMPLETE reason=solid-fallback");
                System.exit(2);
            }
            log("result=%s", probe.failed ? "FAIL" : "PASS");
            System.exit(probe.failed ? 1 : 0);
        } catch (Throwable error) {
            log("result=INCOMPLETE");
            error.printStackTrace();
            System.exit(2);
        }
    }

    private WindowsWorkbenchProbe(Path output, boolean glass) {
        this.output = output;
        this.glass = glass;
        SwingTheme.install(AppTheme.DARK, AccentColor.SKY.color(), null, 13);
        var i18n = new I18nService(Locale.SIMPLIFIED_CHINESE);
        var texts = new HashMap<String, String>();
        SwingWorkbench.TEXT_KEYS.forEach(key -> texts.put(key, i18n.get(key)));
        Runnable noop = () -> {};
        var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, () -> System.exit(2),
                p -> {}, s -> {}, p -> {}, c -> {}, t -> {}, (t, i) -> {}, (s, p) -> {},
                (s, reply) -> reply.accept(List.of()), (t, reply) -> reply.accept(List.of()));
        view = new SwingWorkbench(actions, texts, glass);
        frame = view.frame();
        workArea = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        background = new Frame("JLShell regression backdrop", frame.getGraphicsConfiguration());
        background.setUndecorated(true);
        background.setBackground(Color.GREEN);
        background.setBounds(workArea);
        background.setVisible(true);
        backing = hwnd(background);
        frame.setSize(Math.min(1180, workArea.width - 48), Math.min(760, workArea.height - 48));
        frame.setLocationRelativeTo(null);
        var bar = new JMenuBar();
        for (String key : List.of("menu.file", "menu.connections", "menu.account", "menu.view",
                "workspace.plugins", "menu.settings", "menu.help")) bar.add(new JMenu(texts.get(key)));
        view.setMenuBar(bar);
        view.updateProjects(List.of(), null);
        var profiles = new ArrayList<ConnectionProfile>();
        for (int i = 10; i < 34; i++) {
            String host = "192.0.2." + i;
            profiles.add(new ConnectionProfile("test-" + i, "开发节点 " + host, host, 22, "demo",
                    null, null, "", "", false, null, ConnectionType.SSH, null, null));
        }
        view.updateConnections(List.of(), profiles, Set.of());
        view.updateWelcome(List.of(), List.of());
        view.setGlassStyle(GlassStyle.DEFAULT);
        view.show();
        view.applyTerminalBackdrop(TerminalColorScheme.dark().withOpacity(
                glass ? 1 - ThemeService.DEFAULT_TERMINAL_TRANSPARENCY / 100d : 1));
        tree = Objects.requireNonNull(find(frame, JTree.class, null));
        headerMenus = Objects.requireNonNull(find(frame, JButton.class, "header.menu." + texts.get("menu.file"))).getParent();
        foreground = hwnd(frame);
    }

    private static <T> T find(Container parent, Class<T> type, String name) {
        if (type.isInstance(parent) && (name == null ? parent.isShowing() : name.equals(parent.getName())))
            return type.cast(parent);
        for (Component c : parent.getComponents()) if (c instanceof Container child) {
            var result = find(child, type, name);
            if (result != null) return result;
        }
        return null;
    }

    private void run(int cycles) throws Exception {
        var robot = new Robot();
        edt(() -> {
            var gc = frame.getGraphicsConfiguration();
            var font = tree.getFont();
            log("graphics=%s accelerated=%s scale=%.2f desktopHints=%s swingAA=%s swingContrast=%s",
                    gc.getClass().getName(), gc.getImageCapabilities().isAccelerated(), gc.getDefaultTransform().getScaleX(),
                    Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints"),
                    UIManager.get(RenderingHints.KEY_TEXT_ANTIALIASING), UIManager.get(RenderingHints.KEY_TEXT_LCD_CONTRAST));
            log("font=%s sampleWidth=%d missingGlyphIndex=%d rowHeight=%d", font,
                    tree.getFontMetrics(font).stringWidth(SAMPLE), font.canDisplayUpTo(SAMPLE), tree.getRowHeight());
            log("transparentPainter forcesw=%s forceopt=%s",
                    System.getProperty("sun.java2d.twp.forcesw", "default"),
                    System.getProperty("sun.java2d.twp.forceopt", "default"));
            return null;
        });
        capture(robot, "initial");
        for (int cycle = 1; cycle <= cycles; cycle++) {
            changeState(Frame.ICONIFIED);
            changeState(Frame.MAXIMIZED_BOTH);
            capture(robot, cycle + "-maximized");
            changeState(Frame.ICONIFIED);
            changeState(Frame.MAXIMIZED_BOTH);
            capture(robot, cycle + "-remaximized");
            changeState(Frame.NORMAL);
            capture(robot, cycle + "-normal");
        }
        changeState(Frame.ICONIFIED);
        changeState(Frame.NORMAL);
        // Wait for restore, then exercise the live caption and bottom-right grip.
        Thread.sleep(500);
        motion(false);
        motion(true);
        dragSidebar();
        capture(robot, "restored");
    }

    // Explicit interactive mode. Let the operator drive the real Windows shell, including Snap Assist.
    // No Robot input, screenshots, changes to system settings or synthetic window-state transitions.
    private void checkSnap() throws Exception {
        Thread.sleep(500);
        var initial = edt(this::checkedArea);
        log("snap mode=%s scale=%.2f workArea=%s", initial.mode(), initial.scale(), workArea);
        glassUnavailable = "solid-fallback".equals(initial.mode());
        if (!initial.validMode()) failed = true;
        checkHeader(false);
        var hint = edt(() -> {
            var label = new JLabel("", SwingConstants.CENTER);
            label.setOpaque(true);
            label.setBackground(UIManager.getColor("List.selectionBackground"));
            label.setForeground(UIManager.getColor("List.selectionForeground"));
            frame.getLayeredPane().add(label, JLayeredPane.MODAL_LAYER);
            return label;
        });
        String[] steps = {"点击最大化按钮", "点击还原按钮", "双击标题栏空白处最大化", "双击标题栏空白处还原",
                "拖动标题栏到屏幕顶边并松手最大化", "从标题栏向下拖到屏幕中央还原",
                "拖到左边缘分屏", "按 Esc 关闭贴靠助手，再拖到右边缘分屏"};
        var placement = new WINDOWPLACEMENT();
        placement.length = placement.size();
        for (int i = 0; i < steps.length; i++) {
            String prompt = (i + 1) + "/" + steps.length + "  " + steps[i];
            boolean split = i >= 6;
            boolean maximize = !split && i % 2 == 0;
            Rectangle previous = null;
            int stable = 0;
            long start = System.nanoTime();
            while (stable < 4) {
                if (elapsed(start) > 45_000) throw new TimeoutException(prompt + " " + previous);
                Rectangle bounds = edt(() -> {
                    hint.setText(prompt);
                    hint.setBounds(8, 56, frame.getLayeredPane().getWidth() - 16, 42);
                    return frame.getExtendedState() == (maximize ? Frame.MAXIMIZED_BOTH : Frame.NORMAL)
                            ? frame.getBounds() : null;
                });
                if (!User32.INSTANCE.GetWindowPlacement(foreground, placement).booleanValue())
                    throw new IllegalStateException("Cannot read workbench placement");
                boolean match = bounds != null && placement.showCmd == (maximize ? SW_SHOWMAXIMIZED : SW_SHOWNORMAL);
                if (match && maximize) match = Math.abs(bounds.width - workArea.width) <= 20
                        && Math.abs(bounds.height - workArea.height) <= 20;
                if (match && !maximize && !split) match = bounds.height < workArea.height - 12;
                if (match && split) {
                    // Native frames can include an invisible resize margin. Windows remembers split ratios.
                    match = Math.abs(bounds.height - workArea.height) <= 20 && Math.abs(bounds.y - workArea.y) <= 10
                            && bounds.width < workArea.width * .85
                            && Math.abs(i == 6 ? bounds.x - workArea.x : bounds.getMaxX() - workArea.getMaxX()) <= 12;
                }
                stable = match && bounds.equals(previous) ? stable + 1 : 0;
                previous = bounds;
                Thread.sleep(80);
            }
            log("snap step=%s showCmd=%d bounds=%s", prompt, placement.showCmd, previous);
            if (i == 0) checkHeader(true);
        }
    }

    private void checkHeader(boolean maximized) throws Exception {
        // Take coordinates on the EDT, then let the peer process WM_NCHITTEST without holding Swing locks.
        Point[] points = edt(() -> {
            var root = frame.getContentPane();
            var header = (Container) ((BorderLayout) root.getLayout()).getLayoutComponent(BorderLayout.NORTH);
            var layout = (BorderLayout) header.getLayout();
            Component left = layout.getLayoutComponent(BorderLayout.WEST);
            Component right = layout.getLayoutComponent(BorderLayout.EAST);
            var empty = header.getLocationOnScreen();
            empty.translate((left.getX() + left.getWidth() + right.getX()) / 2, header.getHeight() / 2);
            var menu = find((Container) (headerMenus.isShowing() ? headerMenus : left), JButton.class, null);
            Component button = Objects.requireNonNull(titleButton(frame, maximized ? "Restore" : "Maximize"));
            Point[] result = {empty, center(menu), center(button)};
            var tx = frame.getGraphicsConfiguration().getDefaultTransform();
            for (Point point : result) tx.transform(point, point);
            return result;
        });
        int caption = hit(points[0]), menu = hit(points[1]), button = hit(points[2]);
        log("snap maximized=%s HTCAPTION=%d HTCLIENT=%d HTMAXBUTTON=%d", maximized, caption, menu, button);
        boolean win11 = com.formdev.flatlaf.util.SystemInfo.isWindows_11_orLater;
        if (caption != 2 || menu != 1 || (button != 9 && (win11 || button != 1))) failed = true;
    }

    private static Component titleButton(Container parent, String name) {
        if (parent instanceof JButton b && b.isShowing()
                && name.equals(b.getClientProperty(javax.accessibility.AccessibleContext.ACCESSIBLE_NAME_PROPERTY))) return b;
        for (Component c : parent.getComponents()) if (c instanceof Container child && child.isShowing()) {
            Component match = titleButton(child, name);
            if (match != null) return match;
        }
        return null;
    }

    private static Point center(Component component) {
        Point point = component.getLocationOnScreen();
        point.translate(component.getWidth() / 2, component.getHeight() / 2);
        return point;
    }

    private int hit(Point screen) {
        return User32.INSTANCE.SendMessage(foreground, 0x0084, new WPARAM(0),
                new LPARAM((screen.y << 16) | (screen.x & 0xffff))).intValue();
    }

    // Feed screen coordinates only to our window. Sample real changes to its bounds, not display FPS.
    // Windows handles drags on decorated peers, so for those peers measure the layout path directly.
    private void motion(boolean resize) throws Exception {
        Rectangle start = edt(frame::getBounds);
        Component target = edt(() -> {
            if (!frame.isUndecorated()) return null;
            if (!resize) return ((BorderLayout) frame.getContentPane().getLayout()).getLayoutComponent(BorderLayout.NORTH);
            return Arrays.stream(frame.getLayeredPane().getComponents()).filter(c -> c.isShowing()
                    && (c.getCursor().getType() == Cursor.S_RESIZE_CURSOR
                        || c.getCursor().getType() == Cursor.SE_RESIZE_CURSOR) && c.getWidth() > 100)
                    .findFirst().orElseThrow(() -> new IllegalStateException("Missing resize handle"));
        });
        Point anchor = edt(() -> {
            if (target == null) return new Point();
            var point = target.getLocationOnScreen();
            point.translate(resize ? target.getWidth() - 2 : target.getWidth() / 2, target.getHeight() / 2);
            pointer(target, MouseEvent.MOUSE_MOVED, point);
            pointer(target, MouseEvent.MOUSE_PRESSED, point);
            return point;
        });
        Dimension minimum = edt(frame::getMinimumSize);
        int dx = Math.min(160, start.width - minimum.width);
        int dy = Math.min(96, start.height - minimum.height);
        if (!resize) {
            dx = Math.min(120, workArea.x + workArea.width - start.x - start.width - 4);
            dy = Math.min(48, workArea.y + workArea.height - start.y - start.height - 4);
        }
        if (dx < 10 || dy < 1) throw new IllegalStateException("Insufficient primary screen area");
        long began = System.nanoTime(), last = began;
        int changes = 0, travel = 0;
        double[] dispatch = new double[96], gaps = new double[dispatch.length + 1];
        Rectangle previous = start;
        for (int i = 1; i <= dispatch.length; i++) {
            double phase = Math.min(i, dispatch.length - i) * 2d / dispatch.length;
            int x = (int) Math.round(dx * phase), y = (int) Math.round(dy * phase);
            long before = System.nanoTime();
            Rectangle bounds = edt(() -> {
                if (target != null) pointer(target, MouseEvent.MOUSE_DRAGGED, new Point(
                        anchor.x + (resize ? -x : x), anchor.y + (resize ? -y : y)));
                else if (resize) frame.setSize(start.width - x, start.height - y);
                else frame.setLocation(start.x + x, start.y + y);
                return frame.getBounds();
            });
            dispatch[i - 1] = elapsed(before);
            if (!bounds.equals(previous)) {
                travel = Math.max(travel, resize ? start.width - bounds.width : bounds.x - start.x);
                gaps[changes++] = elapsed(last);
                last = System.nanoTime();
                previous = bounds;
            }
            long delay = 8_333_333L - (System.nanoTime() - before);
            if (delay > 0) TimeUnit.NANOSECONDS.sleep(delay);
        }
        Rectangle end = edt(() -> {
            if (target != null) pointer(target, MouseEvent.MOUSE_RELEASED, anchor);
            return frame.getBounds();
        });
        double duration = elapsed(began);
        if (!end.equals(previous)) gaps[changes++] = elapsed(last);
        if (changes < 2 || travel < dx / 2 || !start.equals(end))
            throw new IllegalStateException("Incomplete motion: " + start + " -> " + end + ", travel=" + travel);
        Arrays.sort(dispatch);
        Arrays.sort(gaps, 0, changes);
        log("motion=%s source=%s samples=%d updates=%d travelPx=%d totalMs=%.1f edtP95Ms=%.2f "
                        + "gapP95Ms=%.2f gapMaxMs=%.2f",
                resize ? "resize" : "move", target == null ? "bounds" : "drag", dispatch.length,
                changes, travel, duration, dispatch[(int) Math.ceil(.95 * dispatch.length) - 1],
                gaps[(int) Math.ceil(.95 * changes) - 1], gaps[changes - 1]);
        Thread.sleep(300);
        if (!start.equals(edt(frame::getBounds))) throw new IllegalStateException("Late window movement");
        if (resize && "glass".equals(initialMode)) edt(() -> {
            if (frame.getShape() == null || !frame.getShape().getBounds().getSize().equals(frame.getSize()))
                throw new IllegalStateException("Stale AWT clip after resize");
            var layers = Arrays.stream(Window.getWindows()).filter(Window::isShowing).toList();
            if (layers.stream().noneMatch(w -> "workbench.shadow".equals(w.getName())
                    && w.getBounds().contains(start))
                    || layers.stream().noneMatch(w -> "workbench.material".equals(w.getName())
                    && w.getX() == start.x + 1 && w.getWidth() == start.width - 2))
                throw new IllegalStateException("Window layers missed the final size");
            return null;
        });
    }

    private static void pointer(Component target, int type, Point screen) {
        Point local = new Point(screen);
        SwingUtilities.convertPointFromScreen(local, target);
        boolean down = type == MouseEvent.MOUSE_PRESSED || type == MouseEvent.MOUSE_DRAGGED;
        boolean button = type == MouseEvent.MOUSE_PRESSED || type == MouseEvent.MOUSE_RELEASED;
        target.dispatchEvent(new MouseEvent(target, type, System.currentTimeMillis(),
                down ? MouseEvent.BUTTON1_DOWN_MASK : 0, local.x, local.y, screen.x, screen.y,
                button ? 1 : 0, false, button ? MouseEvent.BUTTON1 : MouseEvent.NOBUTTON));
    }

    // setExtendedState 会先改变 Java 状态，必须等待 HWND 真正切换。
    private void changeState(int state) throws Exception {
        long start = System.nanoTime();
        edt(() -> {
            if (state == Frame.ICONIFIED) frame.setExtendedState(frame.getExtendedState() | state);
            else {
                frame.setExtendedState(state);
                frame.toFront();
            }
            return null;
        });
        int expected = switch (state) {
            case Frame.ICONIFIED -> SW_SHOWMINIMIZED;
            case Frame.MAXIMIZED_BOTH -> SW_SHOWMAXIMIZED;
            default -> SW_SHOWNORMAL;
        };
        var placement = new WINDOWPLACEMENT();
        placement.length = placement.size();
        do {
            if (!User32.INSTANCE.GetWindowPlacement(foreground, placement).booleanValue())
                throw new IllegalStateException("Could not read the test window state");
            if (placement.showCmd == expected && edt(() -> state == Frame.ICONIFIED
                    ? (frame.getExtendedState() & state) != 0 : frame.getExtendedState() == state && frame.isActive())) {
                log("state=%d nativeShowCmd=%d transitionMs=%.1f", state, placement.showCmd, elapsed(start));
                if (state == Frame.ICONIFIED) Thread.sleep(350);
                return;
            }
            Thread.sleep(10);
        } while (elapsed(start) < 8000);
        throw new IllegalStateException("Window transition timed out: target=" + state + " showCmd=" + placement.showCmd);
    }

    private record Area(Rectangle logical, Rectangle physical, Rectangle text, Rectangle menu, String mode,
                        double scale, boolean validMode, String corners) {}

    private Area checkedArea() throws Exception {
        if (!frame.isActive() || !frame.isShowing() || !background.isShowing() || !background.isOpaque()
                || !foreground.equals(User32.INSTANCE.GetForegroundWindow()))
            throw new IllegalComponentStateException("Workbench is not in the foreground");
        var gc = frame.getGraphicsConfiguration();
        var tx = gc.getDefaultTransform();
        if (gc.getBounds().x != 0 || gc.getBounds().y != 0 || tx.getScaleX() != tx.getScaleY())
            throw new IllegalStateException("The probe requires the Windows primary monitor");
        // Windows 的 GetWindowRect 包含部分不可见的原生缩放边缘，只测实际 Swing 内容。
        Container content = frame.getContentPane();
        Rectangle area = new Rectangle(content.getLocationOnScreen(), content.getSize()).intersection(workArea);
        area.grow(-3, -3);
        Rectangle physical = tx.createTransformedShape(area).getBounds();
        Rectangle bounds = nativeRect(foreground);
        if (area.isEmpty() || !bounds.contains(physical) || !nativeRect(backing).contains(physical))
            throw new IllegalComponentStateException("Test windows do not cover the capture area");
        Set<HWND> layers = new HashSet<>();
        for (Window w : Window.getWindows()) if (w.isShowing()
                && ("workbench.shadow".equals(w.getName()) || "workbench.material".equals(w.getName())))
            layers.add(hwnd(w));
        // 检查工作台上方，以及工作台与纯色背景之间的所有 HWND。即使是透明窗口也不采集第三方内容。
        checkStack(GW_HWNDPREV, physical, layers);
        checkStack(GW_HWNDNEXT, physical, layers);
        var root = frame.getRootPane();
        boolean compatibility = Boolean.TRUE.equals(root.getClientProperty(
                Class.forName("com.jlshell.ui.swing.WindowsFrameMode")));
        boolean active = Boolean.TRUE.equals(root.getClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE));
        String mode = compatibility ? "win10-solid" : active ? "glass" : glass ? "solid-fallback" : "solid";
        boolean validMode = active != frame.isOpaque() && (!active || (!compatibility && glass));
        String corners = "unchecked";
        if (compatibility) {
            corners = nativeCorners(foreground, bounds.width, bounds.height);
            boolean rounded = (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0
                    && gc.getDevice().getFullScreenWindow() != frame;
            validMode &= corners.equals(rounded ? "rounded" : "square");
        }
        var row = tree.getRowBounds(0);
        Point origin = tree.getLocationOnScreen();
        row.translate(origin.x - area.x + 24, origin.y - area.y);
        row.width = tree.getFontMetrics(tree.getFont()).stringWidth(SAMPLE);
        Rectangle menu = new Rectangle();
        if (headerMenus.isShowing()) {
            menu = new Rectangle(headerMenus.getLocationOnScreen(), headerMenus.getSize());
            menu.translate(-area.x, -area.y);
        }
        return new Area(area, physical, tx.createTransformedShape(row).getBounds(),
                tx.createTransformedShape(menu).getBounds(), mode, tx.getScaleX(), validMode, corners);
    }

    // 截图会避开四角，实色窗口也可能仅设置了 HWND 的区域。直接核对设备像素中的四角和四条边。
    private static String nativeCorners(HWND hwnd, int width, int height) {
        var region = GDI32.INSTANCE.CreateRectRgn(0, 0, 0, 0);
        if (region == null) throw new IllegalStateException("Unable to allocate a test region");
        try {
            var read = NativeLibrary.getInstance("user32").getFunction("GetWindowRgn", Function.ALT_CONVENTION);
            if (read.invokeInt(new Object[]{hwnd, region}) == 0) return "square";
            var gdi = NativeLibrary.getInstance("gdi32");
            var bounds = new RECT();
            gdi.getFunction("GetRgnBox", Function.ALT_CONVENTION).invokeInt(new Object[]{region, bounds});
            if (bounds.left != 0 || bounds.top != 0 || bounds.right != width || bounds.bottom != height)
                return "stale";
            var contains = gdi.getFunction("PtInRegion", Function.ALT_CONVENTION);
            int visible = 0;
            for (int x : new int[]{0, width - 1}) {
                if (contains.invokeInt(new Object[]{region, x, height / 2}) == 0) return "clipped";
                for (int y : new int[]{0, height - 1}) {
                    if (contains.invokeInt(new Object[]{region, width / 2, y}) == 0) return "clipped";
                    if (contains.invokeInt(new Object[]{region, x, y}) != 0) visible++;
                }
            }
            return visible == 0 ? "rounded" : visible == 4 ? "square" : "asymmetric";
        } finally {
            GDI32.INSTANCE.DeleteObject(region);
        }
    }

    private static HWND hwnd(Window w) { return new HWND(Native.getWindowPointer(w)); }
    private static Rectangle nativeRect(HWND w) {
        var bounds = new RECT();
        if (!User32.INSTANCE.GetWindowRect(w, bounds)) throw new IllegalComponentStateException("Window bounds unavailable");
        return bounds.toRectangle();
    }

    public interface Dwm extends StdCallLibrary {
        Dwm INSTANCE = Native.load("dwmapi", Dwm.class);
        int DwmGetWindowAttribute(HWND hwnd, int attribute, IntByReference result, int size);
    }

    private void checkStack(int direction, Rectangle area, Set<HWND> layers) {
        HWND current = foreground;
        for (int i = 0; i < 1024; i++) {
            current = User32.INSTANCE.GetWindow(current, new DWORD(direction));
            if (current == null) {
                if (direction == GW_HWNDPREV) return;
                break;
            }
            if (backing.equals(current) && direction == GW_HWNDNEXT && User32.INSTANCE.IsWindowVisible(current)) return;
            if (!layers.contains(current) && User32.INSTANCE.IsWindowVisible(current) && nativeRect(current).intersects(area)) {
                var cloaked = new IntByReference();
                // DWMWA_CLOAKED，排除其他虚拟桌面上未参与当前合成的窗口。
                if (Dwm.INSTANCE.DwmGetWindowAttribute(current, 14, cloaked, Integer.BYTES) != 0 || cloaked.getValue() == 0)
                    break;
            }
        }
        throw new IllegalComponentStateException("Window stack obstructed or test backdrop unavailable");
    }

    private void capture(Robot robot, String phase) throws Exception {
        Thread.sleep(500); // 等待系统动画与毛玻璃延迟恢复，避免通过强制 repaint 掩盖缺陷。
        long start = System.nanoTime();
        long deadline = start + TimeUnit.SECONDS.toNanos(6);
        int retries = 0;
        // 只重试临时遮挡和窗口状态变化。每次从头检查，前后任何一次校验失败都不分析、不落盘。
        do {
            BufferedImage image = null;
            try {
                Area area = edt(this::checkedArea, deadline - System.nanoTime());
                if (deadline - System.nanoTime() <= 0) break;
                image = (BufferedImage) robot.createMultiResolutionScreenCapture(area.logical()).getResolutionVariants().getLast();
                if (area.equals(edt(this::checkedArea, deadline - System.nanoTime()))) {
                    if (retries > 0) log("capture=%s retries=%d elapsedMs=%.1f", phase, retries, elapsed(start));
                    saveCapture(phase, area, image);
                    return;
                }
                if (retries == 0) log("capture=%s waiting=window-state-changed", phase);
            } catch (ExecutionException error) {
                if (!(error.getCause() instanceof IllegalComponentStateException)) throw error;
                if (retries == 0) log("capture=%s waiting=%s", phase, error.getCause().getMessage());
            } catch (TimeoutException timeout) {
                break;
            } finally {
                if (image != null) image.flush();
            }
            retries++;
            TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(200), deadline - System.nanoTime()));
        } while (deadline - System.nanoTime() > 0);
        throw new IllegalStateException("No safe capture within 6 seconds for " + phase);
    }

    private void saveCapture(String phase, Area area, BufferedImage image) throws Exception {
        if (initialMode == null) initialMode = area.mode();
        if ("solid-fallback".equals(area.mode())) glassUnavailable = true;
        int leaks = 0, edges = 0, colored = 0, menuEdges = 0, menuColored = 0;
        int edge = (int) Math.ceil(10 * area.scale());
        int w = image.getWidth(), h = image.getHeight();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if ((x < edge || x >= w - edge) && (y < edge || y >= h - edge)) continue;
            int rgb = image.getRGB(x, y);
            int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
            if (g > 210 && r < 45 && b < 45) leaks++;
            if (g > 70 && g < 170) {
                // 同时报告两个区域的彩色边缘和中间亮度像素数。系统关闭 ClearType 时不做失败判定。
                if (area.text().contains(x, y)) {
                    edges++;
                    if (Math.abs(r - b) > 38) colored++;
                } else if (area.menu().contains(x, y)) {
                    menuEdges++;
                    if (Math.abs(r - b) > 38) menuColored++;
                }
            }
        }
        if (leaks > 16 || !area.validMode() || !initialMode.equals(area.mode())
                || edges == 0 || (!area.menu().isEmpty() && menuEdges == 0)) failed = true;
        String file = (glass ? "glass-" : "solid-") + phase + ".png";
        log("phase=%s actual=%s pixels=%dx%d exposedGreen=%d textColorEdges=%d textMidtones=%d "
                        + "menuVisible=%s menuColorEdges=%d menuMidtones=%d corners=%s file=%s",
                phase, area.mode(), w, h, leaks, colored, edges, !area.menu().isEmpty(), menuColored, menuEdges,
                area.corners(), file);
        ImageIO.write(image, "png", output.resolve(file).toFile());
    }

    // 将鼠标事件限定在真实的侧边栏分隔条内，不接管系统鼠标。测量 EDT 往返，非显示器帧率。
    private void dragSidebar() throws Exception {
        var split = edt(() -> {
            for (Container c = tree.getParent(); c != null; c = c.getParent())
                if (c instanceof JSplitPane pane && pane.getOrientation() == JSplitPane.HORIZONTAL_SPLIT)
                    return pane;
            throw new IllegalStateException("Sidebar divider not found");
        });
        var divider = edt(() -> ((BasicSplitPaneUI) split.getUI()).getDivider());
        int origin = edt(divider::getX);
        double[] samples = new double[60];
        long began = System.nanoTime();
        drag(divider, MouseEvent.MOUSE_PRESSED, origin);
        int distance = 0, previous = origin, changes = 0;
        for (int i = 0; i < samples.length; i++) {
            long start = System.nanoTime();
            int x = drag(divider, MouseEvent.MOUSE_DRAGGED, origin + 4 * Math.min(i + 1, 59 - i));
            samples[i] = elapsed(start);
            if (x != previous) changes++;
            previous = x;
            distance = Math.max(distance, x - origin);
            Thread.sleep(Math.max(0, 16 - (long) samples[i]));
        }
        drag(divider, MouseEvent.MOUSE_RELEASED, origin);
        int end = edt(divider::getX);
        if (end != previous) changes++;
        Arrays.sort(samples);
        log("dragSamples=60 travelPx=%d edtMedianMs=%.2f edtP95Ms=%.2f edtMaxMs=%.2f "
                        + "updates=%d totalMs=%.1f startX=%d endX=%d",
                distance, samples[29], samples[56], samples[59], changes, elapsed(began), origin, end);
        if (distance < 1) throw new IllegalStateException("Sidebar divider did not move");
        if (end != origin) throw new IllegalStateException("Sidebar divider missed its original position");
    }

    private static int drag(Component target, int type, int x) throws Exception {
        return edt(() -> {
            boolean moving = type == MouseEvent.MOUSE_DRAGGED;
            target.dispatchEvent(new MouseEvent(target, type, System.currentTimeMillis(),
                    type == MouseEvent.MOUSE_RELEASED ? 0 : MouseEvent.BUTTON1_DOWN_MASK,
                    x - target.getX() + 1, 10, 1, false, moving ? 0 : MouseEvent.BUTTON1));
            return target.getX();
        });
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        return edt(action, TimeUnit.SECONDS.toNanos(15));
    }

    private static <T> T edt(Callable<T> action, long timeoutNanos) throws Exception {
        if (timeoutNanos <= 0) throw new TimeoutException();
        var result = new FutureTask<>(action);
        SwingUtilities.invokeLater(result);
        return result.get(timeoutNanos, TimeUnit.NANOSECONDS);
    }

    private static double elapsed(long start) { return (System.nanoTime() - start) / 1e6; }
    private static void log(String format, Object... args) {
        System.out.printf(Locale.ROOT, "PROBE " + format + "%n", args);
    }
}
