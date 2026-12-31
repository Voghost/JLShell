package com.jlshell.ui.swing;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.ui.FlatTitlePane;
import com.formdev.flatlaf.util.SystemInfo;
import com.sun.jna.CallbackReference;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser.MONITORINFO;
import com.sun.jna.platform.win32.WinUser.WindowProc;
import java.awt.*;
import java.awt.event.*;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.accessibility.AccessibleContext;
import javax.swing.*;
import org.slf4j.LoggerFactory;
import static com.sun.jna.platform.win32.WinUser.*;

/** Native caption gestures for the two workbench modes that cannot use FlatLaf's decorated peer. */
final class WindowsSnapSupport extends ComponentAdapter {
    static final int CLIENT = 1, CAPTION = 2, MAX_BUTTON = 9;
    private final JFrame frame;
    private final JComponent header;
    private Hook hook;
    private boolean pending;

    static void install(JFrame frame, JComponent header) {
        if (SystemInfo.isWindows_10_orLater && frame.isUndecorated() && frame.isResizable())
            new WindowsSnapSupport(frame, header);
    }

    private WindowsSnapSupport(JFrame frame, JComponent header) {
        this.frame = frame;
        this.header = header;
        frame.addComponentListener(this);
        header.addComponentListener(this);
        for (Component group : header.getComponents()) {
            group.addComponentListener(this);
            // Terminal focus moves the session button into the centre group.
            if (group instanceof Container c)
                for (Component child : c.getComponents()) if (child instanceof JButton) child.addComponentListener(this);
        }
        frame.addWindowStateListener(e -> schedule());
        frame.addPropertyChangeListener("graphicsConfiguration", e -> schedule());
        var root = frame.getRootPane();
        root.addPropertyChangeListener(FlatClientProperties.FULL_WINDOW_CONTENT_BUTTONS_BOUNDS, e -> schedule());
        root.addPropertyChangeListener("UI", e -> schedule());
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { hook = null; }
        });
    }

    @Override public void componentShown(ComponentEvent e) {
        if (e.getComponent() == frame && hook == null && frame.isShowing()) {
            try {
                hook = Hook.attach(new HWND(Native.getWindowPointer(frame)), layout());
            } catch (LinkageError | RuntimeException unavailable) {
                LoggerFactory.getLogger(getClass()).warn("Windows Snap unavailable, using Swing caption drag", unavailable);
            }
        }
        schedule();
    }
    @Override public void componentResized(ComponentEvent e) { schedule(); }
    @Override public void componentMoved(ComponentEvent e) { if (e.getComponent() != frame) schedule(); }
    @Override public void componentHidden(ComponentEvent e) { schedule(); }

    private void schedule() {
        if (pending || hook == null) return;
        pending = true;
        EventQueue.invokeLater(() -> {
            pending = false;
            if (hook != null && frame.isShowing()) hook.layout = layout();
        });
    }

    // Snapshot only on the EDT. Windows can synchronously query the HWND while Swing holds the tree lock.
    private Layout layout() {
        var config = frame.getGraphicsConfiguration();
        var bounds = SwingUtilities.convertRectangle(header, dragArea(header), frame);
        Rectangle button = new Rectangle();
        if (SystemInfo.isWindows_11_orLater) {
            for (Component c : frame.getLayeredPane().getComponents()) {
                if (c instanceof FlatTitlePane title && title.isShowing()) {
                    var max = maximizeButton(title);
                    if (max != null) button = SwingUtilities.convertRectangle(max.getParent(), max.getBounds(), frame);
                }
            }
        }
        boolean enabled = header.isShowing() && frame.isResizable() && (frame.getExtendedState() & Frame.ICONIFIED) == 0
                && config.getDevice().getFullScreenWindow() != frame;
        return new Layout(bounds, button, config.getDefaultTransform().getScaleX(),
                (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) != 0, enabled);
    }

    static Rectangle dragArea(JComponent header) {
        var bounds = new Rectangle(header.getSize());
        if (header.getLayout() instanceof BorderLayout border) {
            int left = bounds.x, right = bounds.x + bounds.width;
            Component start = border.getLayoutComponent(BorderLayout.WEST);
            Component end = border.getLayoutComponent(BorderLayout.EAST);
            if (start != null && start.isVisible()) left += start.getX() + start.getWidth();
            if (end != null && end.isVisible()) right = bounds.x + end.getX();
            if (border.getLayoutComponent(BorderLayout.CENTER) instanceof Container center && center.isVisible()) {
                for (Component child : center.getComponents())
                    if (child.isVisible()) left = Math.max(left, center.getX() + child.getX() + child.getWidth());
            }
            bounds.setBounds(left, bounds.y, Math.max(0, right - left), bounds.height);
        }
        return bounds;
    }

    static JButton maximizeButton(Container parent) {
        for (Component c : parent.getComponents()) {
            if (!c.isVisible()) continue;
            if (c instanceof JButton button) {
                Object name = button.getClientProperty(AccessibleContext.ACCESSIBLE_NAME_PROPERTY);
                if ("Maximize".equals(name) || "Restore".equals(name)) return button;
            } else if (c instanceof Container child) {
                var match = maximizeButton(child);
                if (match != null) return match;
            }
        }
        return null;
    }

    record Layout(Rectangle caption, Rectangle button, double scale, boolean maximized, boolean enabled) {
        int hit(int x, int y) {
            if (!enabled) return CLIENT;
            if (covers(button, x, y)) return MAX_BUTTON;
            // Leave the Swing resize strip, application menus and window buttons in the client area.
            if (!maximized && y < Math.round(5 * scale)) return CLIENT;
            return covers(caption, x, y) ? CAPTION : CLIENT;
        }

        private boolean covers(Rectangle r, int x, int y) {
            return x >= Math.round(r.x * scale) && x < Math.round((r.x + r.width) * scale)
                    && y >= Math.round(r.y * scale) && y < Math.round((r.y + r.height) * scale);
        }
    }

    static int snapStyle(int current) {
        return (current & ~WS_POPUP) | WS_CAPTION | WS_SYSMENU | WS_THICKFRAME | WS_MAXIMIZEBOX | WS_MINIMIZEBOX;
    }

    static Point localPoint(int packed, int left, int top) {
        return new Point((short) packed - left, (short) (packed >>> 16) - top);
    }

    static void writeMaximizedBounds(Pointer minMax, RECT monitor, RECT area) {
        // MINMAXINFO consists of five POINTs. Only replace ptMaxSize and ptMaxPosition.
        // Keep AWT's minimum and maximum tracking limits intact.
        minMax.write(2L * Integer.BYTES, new int[] {area.right - area.left, area.bottom - area.top,
                area.left - monitor.left, area.top - monitor.top}, 0, 4);
    }

    // Keep JNA's callback alive until Windows has finished destroying this particular peer.
    // Do not call Swing here, or consume AWT's size, activation, DPI or window state notifications.
    private static final class Hook implements WindowProc {
        private static final Set<Hook> LIVE = ConcurrentHashMap.newKeySet();
        private static final int MINMAX = 0x24, NC_DESTROY = 0x82, NC_CALCSIZE = 0x83, NC_HITTEST = 0x84,
                NC_PAINT = 0x85, NC_ACTIVATE = 0x86, NC_MOVE = 0xa0, NC_DOWN = 0xa1, NC_UP = 0xa2, NC_DOUBLE = 0xa3;
        private static final int WM_MOUSEMOVE = 0x200, WM_LBUTTONDOWN = 0x201, WM_LBUTTONUP = 0x202;
        private static final int FRAME_FLAGS = SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER
                | SWP_NOACTIVATE | SWP_NOOWNERZORDER;
        private final User32 api = User32.INSTANCE;
        private volatile Layout layout;
        private volatile Pointer previous;
        private volatile boolean active;

        static Hook attach(HWND hwnd, Layout layout) {
            var hook = new Hook();
            hook.layout = layout;
            var api = hook.api;
            int style = api.GetWindowLong(hwnd, GWL_STYLE);
            hook.previous = api.GetWindowLongPtr(hwnd, GWL_WNDPROC).toPointer();
            if (style == 0 || hook.previous == null) throw new IllegalStateException("Missing workbench peer");
            Pointer address = CallbackReference.getFunctionPointer(hook);
            LIVE.add(hook);
            Pointer prior = api.SetWindowLongPtr(hwnd, GWL_WNDPROC, address);
            if (prior == null) {
                LIVE.remove(hook);
                throw new IllegalStateException("Cannot install workbench caption procedure");
            }
            hook.previous = prior;
            hook.active = true;
            try {
                if (api.SetWindowLong(hwnd, GWL_STYLE, snapStyle(style)) == 0
                        || !api.SetWindowPos(hwnd, null, 0, 0, 0, 0, FRAME_FLAGS))
                    throw new IllegalStateException("Cannot enable native window positioning");
                return hook;
            } catch (RuntimeException | LinkageError error) {
                hook.active = false;
                api.SetWindowLong(hwnd, GWL_STYLE, style);
                api.SetWindowPos(hwnd, null, 0, 0, 0, 0, FRAME_FLAGS);
                throw error;
            }
        }

        @Override public LRESULT callback(HWND hwnd, int msg, WPARAM w, LPARAM l) {
            if (msg == NC_DESTROY) {
                try { return api.CallWindowProc(previous, hwnd, msg, w, l); }
                finally { LIVE.remove(this); }
            }
            if (active) {
                switch (msg) {
                    // The OS needs a resizable overlapped window for Snap. Swing still paints the whole frame.
                    case NC_CALCSIZE, NC_PAINT -> { return new LRESULT(0); }
                    case NC_ACTIVATE -> l = new LPARAM(-1);
                    case MINMAX -> {
                        var result = api.CallWindowProc(previous, hwnd, msg, w, l);
                        if (layout.enabled && l.longValue() != 0) constrainMaximize(hwnd, l);
                        return result;
                    }
                    case NC_HITTEST -> {
                        if (!api.IsWindowEnabled(hwnd)) return new LRESULT(CLIENT);
                        var point = point(hwnd, l);
                        return new LRESULT(point == null ? CLIENT : layout.hit(point.x, point.y));
                    }
                    case NC_MOVE, NC_DOWN, NC_UP, NC_DOUBLE -> {
                        if (w.intValue() == MAX_BUTTON) {
                            // Windows sees NC hover for the snap flyout. Route button presses through
                            // the existing FlatLaf button model (including press-drag-out cancellation).
                            var p = point(hwnd, l);
                            if (p != null) {
                                int client = msg == NC_MOVE ? WM_MOUSEMOVE : msg == NC_UP ? WM_LBUTTONUP : WM_LBUTTONDOWN;
                                var result = api.CallWindowProc(previous, hwnd, client,
                                        new WPARAM(client == WM_LBUTTONDOWN ? 1 : 0),
                                        new LPARAM((p.x & 0xffff) | (p.y << 16)));
                                if (msg != NC_MOVE) return result;
                            }
                        }
                    }
                }
            }
            return api.CallWindowProc(previous, hwnd, msg, w, l);
        }

        private Point point(HWND hwnd, LPARAM l) {
            var rect = new RECT();
            return api.GetWindowRect(hwnd, rect) ? localPoint(l.intValue(), rect.left, rect.top) : null;
        }

        // Without the default non-client insets, the standard maximized rect would spill past the work area.
        private void constrainMaximize(HWND hwnd, LPARAM l) {
            var info = new MONITORINFO();
            var monitor = api.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
            if (monitor == null || !api.GetMonitorInfo(monitor, info).booleanValue()) return;
            writeMaximizedBounds(new Pointer(l.longValue()), info.rcMonitor, info.rcWork);
        }
    }
}
