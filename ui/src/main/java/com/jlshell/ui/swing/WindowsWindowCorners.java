package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatNativeWindowsLibrary;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.HRGN;
import com.sun.jna.platform.win32.WinDef.RECT;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import javax.swing.*;
import org.slf4j.LoggerFactory;

/** Clip the window itself, including the caption, backdrop and status bar. EDT only. */
final class WindowsWindowCorners extends ComponentAdapter {
    private static final int DIAMETER = 24;
    private final Window window;
    private boolean nativeCorners;
    private boolean ownsRegion;
    private boolean masked;

    private WindowsWindowCorners(Window window) {
        this.window = window;
    }

    // Plugin progress and JOptionPane dialogs may bypass the host's custom title bar.
    static void followOwnedDialogs() {
        if (!SystemInfo.isWindows_10_orLater) return;
        Toolkit.getDefaultToolkit().addAWTEventListener(event -> {
            if (event.getID() != WindowEvent.WINDOW_OPENED || !(event.getSource() instanceof JDialog dialog)
                    || dialog.getShape() != null || dialog.getType() == Window.Type.POPUP) return;
            for (Window owner = dialog.getOwner(); owner != null; owner = owner.getOwner()) {
                if (owner instanceof RootPaneContainer host
                        && host.getRootPane().getClientProperty(WindowsWindowCorners.class) != null) {
                    install(dialog);
                    return;
                }
            }
        }, AWTEvent.WINDOW_EVENT_MASK);
    }

    static void install(Window window) {
        if (!SystemInfo.isWindows_10_orLater || !(window instanceof JFrame || window instanceof JDialog)) return;
        var host = (RootPaneContainer) window;
        var root = host.getRootPane();
        if (root.getClientProperty(WindowsWindowCorners.class) != null) return;
        var corners = new WindowsWindowCorners(window);
        root.putClientProperty(WindowsWindowCorners.class, corners);
        root.addPropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, event -> corners.refresh());
        window.addComponentListener(corners);
        window.addWindowStateListener(event -> corners.refresh());
        window.addPropertyChangeListener("graphicsConfiguration", event -> SwingUtilities.invokeLater(corners::refresh));
        window.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent event) {
                corners.nativeCorners = corners.ownsRegion = corners.masked = false;
            }
        });
        if (window.isShowing()) corners.refresh();
    }

    static void afterComposition(JRootPane root) {
        if (root.getClientProperty(WindowsWindowCorners.class) instanceof WindowsWindowCorners corners) {
            // Rebinding acrylic can reset the HWND clip without changing BACKDROP_ACTIVE.
            corners.refresh();
        }
    }

    @Override public void componentShown(ComponentEvent event) { refresh(); }
    @Override public void componentResized(ComponentEvent event) { refresh(); }

    static RoundRectangle2D outline(int width, int height, int state, boolean fullScreen) {
        if (width <= 0 || height <= 0 || fullScreen || (state & Frame.MAXIMIZED_BOTH) != 0) return null;
        return new RoundRectangle2D.Double(0, 0, width, height, DIAMETER, DIAMETER);
    }

    static boolean rounded(Window window) {
        int state = window instanceof Frame frame ? frame.getExtendedState() : Frame.NORMAL;
        return (state & Frame.MAXIMIZED_BOTH) == 0
                && window.getGraphicsConfiguration().getDevice().getFullScreenWindow() != window;
    }

    private void refresh() {
        if (!window.isShowing() || nativeCorners) return;
        int state = window instanceof Frame frame ? frame.getExtendedState() : Frame.NORMAL;
        if ((state & Frame.ICONIFIED) != 0) return;
        var device = window.getGraphicsConfiguration().getDevice();
        var shape = outline(window.getWidth(), window.getHeight(), state, device.getFullScreenWindow() == window);
        boolean undecorated = window instanceof Frame frame ? frame.isUndecorated() : ((Dialog) window).isUndecorated();
        try {
            // Layered acrylic windows do not receive automatic DWM rounding.
            if (undecorated && (!ownsRegion || !window.isOpaque())
                    && device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
                try {
                    window.setShape(shape);
                    if (window.isOpaque()) return;
                    // AWT stores a logical Shape. Apply an exact device-pixel region to the
                    // composition surface too, including after DPI changes and restore.
                    applyRegion(shape != null);
                    return;
                } catch (UnsupportedOperationException unsupported) {
                    // A display driver may report support but reject the actual shape.
                }
            }
            // Decorated frames reject Window.setShape(). Keep native shadows and resizing where possible.
            if (!undecorated && !ownsRegion && requestNativeCorners()) {
                nativeCorners = true;
                return;
            }
            applyRegion(shape != null);
        } catch (RuntimeException | LinkageError error) {
            LoggerFactory.getLogger(WindowsWindowCorners.class).debug("Window rounding unavailable", error);
        }
    }

    private boolean requestNativeCorners() {
        if (!SystemInfo.isWindows_11_orLater) return false;
        try {
            if (!FlatNativeWindowsLibrary.isLoaded()) return false;
            long hwnd = FlatNativeWindowsLibrary.getHWND(window);
            return hwnd != 0 && FlatNativeWindowsLibrary.setWindowCornerPreference(hwnd, FlatNativeWindowsLibrary.DWMWCP_ROUND);
        } catch (LinkageError unavailable) {
            return false;
        }
    }

    private void updateMask(HWND hwnd, HRGN region) {
        if (region == null && !masked) return;
        try {
            if (WindowsWindowBackdrop.mask(hwnd, region)) masked = region != null;
        } catch (RuntimeException | LinkageError unavailable) {
            LoggerFactory.getLogger(WindowsWindowCorners.class).debug("Backdrop mask unavailable", unavailable);
        }
    }

    // GetWindowRect includes the non-client area in device pixels.
    private void applyRegion(boolean rounded) {
        if (!rounded && !ownsRegion && !masked) return;
        var hwnd = new HWND(Native.getWindowPointer(window));
        boolean glass = !window.isOpaque() && WorkbenchGlass.active(((RootPaneContainer) window).getRootPane());
        if (!rounded || !glass) updateMask(hwnd, null);
        if (!rounded) {
            if (User32.INSTANCE.SetWindowRgn(hwnd, null, true) != 0) ownsRegion = false;
            return;
        }
        var bounds = new RECT();
        if (!User32.INSTANCE.GetWindowRect(hwnd, bounds)) return;
        int width = bounds.right - bounds.left, height = bounds.bottom - bounds.top;
        if (width <= 0 || height <= 0) return;
        var scale = window.getGraphicsConfiguration().getDefaultTransform();
        // GDI excludes the bottom and right edges of the rounded rectangle.
        var region = GDI32.INSTANCE.CreateRoundRectRgn(0, 0, width + 1, height + 1,
                (int) Math.round(DIAMETER * scale.getScaleX()), (int) Math.round(DIAMETER * scale.getScaleY()));
        if (region == null) return;
        // SetWindowRgn transfers ownership to Windows only on success.
        boolean transferred = false;
        try {
            if (glass) updateMask(hwnd, region);
            transferred = User32.INSTANCE.SetWindowRgn(hwnd, region, true) != 0;
            if (transferred) ownsRegion = true;
        } finally {
            if (!transferred) GDI32.INSTANCE.DeleteObject(region);
        }
    }
}
