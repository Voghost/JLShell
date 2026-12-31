package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatNativeWindowsLibrary;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.RECT;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import javax.swing.*;
import org.slf4j.LoggerFactory;

/** Clip the window itself, including the caption, backdrop and status bar. EDT only. */
public final class WindowsWindowCorners extends ComponentAdapter {
    static final int RADIUS = 8;
    private static final int DIAMETER = RADIUS * 2;
    // A binary HWND region must leave room for the glass pane's fractional edge
    // pixels. Keep only the outermost, fully transparent tips out of hit testing.
    private static final int GUARD_DIAMETER = RADIUS;
    private final Window window;
    private boolean nativeCorners;
    private boolean ownsRegion;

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
                corners.nativeCorners = corners.ownsRegion = false;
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
    @Override public void componentResized(ComponentEvent event) {
        JRootPane root = ((RootPaneContainer) window).getRootPane();
        // During a live drag update the actual HWND once. Updating AWT's cached
        // logical shape as well would install two native regions on every tick.
        if (WindowsWorkbenchLayers.resizing(root) && window.isShowing() && !window.isOpaque()
                && (!(window instanceof JFrame frame) || frame.getExtendedState() == Frame.NORMAL)
                && window.getGraphicsConfiguration().getDevice().getFullScreenWindow() != window) {
            try {
                if (applyRegion(true, false)) return;
            } catch (RuntimeException | LinkageError unavailable) {
                // Fall back to the ordinary AWT shape path on unsupported drivers.
            }
        }
        refresh();
    }

    static RoundRectangle2D outline(int width, int height, int state, boolean fullScreen) {
        return outline(width, height, state, fullScreen, DIAMETER);
    }

    private static RoundRectangle2D outline(int width, int height, int state, boolean fullScreen, int diameter) {
        if (width <= 0 || height <= 0 || fullScreen || (state & Frame.MAXIMIZED_BOTH) != 0) return null;
        return new RoundRectangle2D.Double(0, 0, width, height, diameter, diameter);
    }

    private int nativeDiameter() {
        return !window.isOpaque() && window instanceof JFrame frame
                && frame.getGlassPane() instanceof WindowsWorkbenchBorder border && border.isVisible()
                ? GUARD_DIAMETER : DIAMETER;
    }

    private void refresh() {
        if (!window.isShowing() || nativeCorners) return;
        int state = window instanceof Frame frame ? frame.getExtendedState() : Frame.NORMAL;
        if ((state & Frame.ICONIFIED) != 0) return;
        var device = window.getGraphicsConfiguration().getDevice();
        // Only a window carrying its own rectangular accent must stay square.
        // Workbench and dialog materials have separate HWNDs inside the rounded outline.
        JRootPane root = ((RootPaneContainer) window).getRootPane();
        boolean fullAccent = !window.isOpaque() && WorkbenchGlass.active(root)
                && root.getClientProperty(WindowsWorkbenchLayers.class) == null;
        var shape = fullAccent ? null : outline(window.getWidth(), window.getHeight(), state,
                device.getFullScreenWindow() == window, nativeDiameter());
        boolean undecorated = window instanceof Frame frame ? frame.isUndecorated() : ((Dialog) window).isUndecorated();
        // A solid compatibility frame has no non-client area. Clip its one HWND at
        // the actual device size, without creating a layered window or a second clip.
        if (Boolean.TRUE.equals(root.getClientProperty(WindowsFrameMode.class)) && window.getShape() == null) {
            try {
                if (applyRegion(shape != null, true)) return;
            } catch (RuntimeException | LinkageError unavailable) {
                // Restricted desktops can still support the AWT shape below.
            }
        }
        try {
            // Layered acrylic windows do not receive automatic DWM rounding.
            if (undecorated && device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
                try {
                    window.setShape(shape);
                    // AWT replaced our region. Keep its logical shape current after disabling glass.
                    ownsRegion = false;
                    var scale = window.getGraphicsConfiguration().getDefaultTransform();
                    double width = window.getWidth() * scale.getScaleX();
                    double height = window.getHeight() * scale.getScaleY();
                    if (window.isOpaque() && width == Math.rint(width) && height == Math.rint(height)) return;
                    // AWT stores a logical Shape. Apply an exact device-pixel region to the
                    // composition surface too. At fractional DPI the opaque peer can
                    // also round a resized right/bottom edge differently from Win32.
                    applyRegion(shape != null, true);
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
            applyRegion(shape != null, true);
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

    /** Fallback for opaque menus and notification popups when AWT shaping is unavailable. */
    public static boolean roundPopup(JWindow popup, int diameter) {
        if (!SystemInfo.isWindows_10_orLater || !popup.isDisplayable() || diameter <= 0) return false;
        try {
            return setRoundedRegion(popup, diameter, true);
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private boolean applyRegion(boolean rounded, boolean redraw) {
        if (!rounded) {
            if (!ownsRegion) return true;
            var hwnd = new HWND(Native.getWindowPointer(window));
            if (User32.INSTANCE.SetWindowRgn(hwnd, null, true) == 0) return false;
            ownsRegion = false;
        } else {
            if (!setRoundedRegion(window, nativeDiameter(), redraw)) return false;
            ownsRegion = true;
        }
        return true;
    }

    // GetWindowRect includes the non-client area in device pixels.
    private static boolean setRoundedRegion(Window window, int diameter, boolean redraw) {
        var hwnd = new HWND(Native.getWindowPointer(window));
        var bounds = new RECT();
        if (!User32.INSTANCE.GetWindowRect(hwnd, bounds)) return false;
        int width = bounds.right - bounds.left, height = bounds.bottom - bounds.top;
        if (width <= 0 || height <= 0) return false;
        var scale = window.getGraphicsConfiguration().getDefaultTransform();
        // GDI excludes the bottom and right edges of the rounded rectangle.
        var region = GDI32.INSTANCE.CreateRoundRectRgn(0, 0, width + 1, height + 1,
                (int) Math.round(diameter * scale.getScaleX()), (int) Math.round(diameter * scale.getScaleY()));
        if (region == null) return false;
        // SetWindowRgn transfers ownership to Windows only on success.
        boolean transferred = false;
        try {
            transferred = User32.INSTANCE.SetWindowRgn(hwnd, region, redraw) != 0;
            return transferred;
        } finally {
            if (!transferred) GDI32.INSTANCE.DeleteObject(region);
        }
    }
}
