package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatDropShadowBorder;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.RECT;
import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import org.slf4j.LoggerFactory;
import static com.sun.jna.platform.win32.WinUser.*;

/** Windows workbench and dialogs. Acrylic covers a whole HWND, even outside its window region. */
final class WindowsWorkbenchLayers extends ComponentAdapter {
    // Swing clips the bars relative to the frame. Windows rounds the material's
    // screen Y and height independently. Extend under both opaque bars to cover
    // both rounding errors as the frame moves at fractional DPI.
    private static final int BAR_OVERLAP = 2;
    private static final int WS_EX_TOOLWINDOW = 0x80, WS_EX_NOACTIVATE = 0x08000000;
    private static final int PASSIVE = WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE | WS_EX_LAYERED | WS_EX_TRANSPARENT;
    private final Window window;
    private final JComponent header, status;
    private final FlatDropShadowBorder border = new FlatDropShadowBorder(
            Color.BLACK, new Insets(12, 17, 22, 17), .30f);
    private Window material, shadow;
    private boolean active, pending, restackPending, resizing;

    WindowsWorkbenchLayers(Window window, JComponent header, JComponent status) {
        this.window = window;
        this.header = header;
        this.status = status;
        ((RootPaneContainer) window).getRootPane().putClientProperty(WindowsWorkbenchLayers.class, this);
        window.addComponentListener(this);
        header.addComponentListener(this);
        if (status != null) {
            status.addComponentListener(this);
            status.addHierarchyListener(e -> {
                if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) scheduleLayout();
            });
        }
        window.addPropertyChangeListener("graphicsConfiguration", e -> scheduleLayout());
        var lifecycle = new WindowAdapter() {
            @Override public void windowActivated(WindowEvent e) { scheduleLayout(); }
            @Override public void windowDeactivated(WindowEvent e) { scheduleLayout(); }
            @Override public void windowStateChanged(WindowEvent e) { scheduleLayout(); }
            @Override public void windowClosed(WindowEvent e) { dispose(); }
        };
        window.addWindowListener(lifecycle);
        if (window instanceof Frame) window.addWindowStateListener(lifecycle);
    }

    static void resizing(JRootPane root, boolean live) {
        if (!(root.getClientProperty(WindowsWorkbenchLayers.class) instanceof WindowsWorkbenchLayers layers)
                || layers.resizing == live) return;
        layers.resizing = live;
        // The shadow is a separate, full-window ARGB surface. Reallocate it once on
        // release, keeping the outline, native clip and real material live throughout.
        if (live) {
            if (layers.shadow != null) layers.shadow.setVisible(false);
        } else {
            WindowsWindowCorners.afterComposition(root);
            layers.scheduleLayout();
        }
    }

    static boolean resizing(JRootPane root) {
        return root.getClientProperty(WindowsWorkbenchLayers.class) instanceof WindowsWorkbenchLayers layers
                && layers.resizing;
    }

    boolean apply(boolean requested, boolean light, int strength) {
        active = false;
        try {
            if (requested && WindowsWindowBackdrop.allowed() && visible()) {
                if (window.isOpaque()) window.setBackground(new Color(0, true));
                if (material == null) material = newLayer(false);
                positionMaterial(true);
                active = WindowsWindowBackdrop.enable(Native.load("user32", WindowsWindowBackdrop.Composition.class),
                        Native.getWindowPointer(material), light, strength);
            }
            return active;
        } finally {
            if (!active) {
                if (material != null) material.dispose();
                material = null;
                WindowsWindowBackdrop.restoreOpaque(window);
            }
            layoutShadow(true);
        }
    }

    private boolean visible() {
        return window.isShowing() && (!(window instanceof Frame frame) || (frame.getExtendedState() & Frame.ICONIFIED) == 0);
    }

    private boolean rounded() {
        return (!(window instanceof Frame frame) || (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0)
                && window.getGraphicsConfiguration().getDevice().getFullScreenWindow() != window;
    }

    static Rectangle body(Rectangle bounds, int headerHeight, int statusHeight, boolean rounded) {
        int guard = rounded ? WindowsWindowCorners.RADIUS : 0;
        int top = Math.max(guard, headerHeight - BAR_OVERLAP);
        int bottom = Math.max(guard, statusHeight - BAR_OVERLAP);
        int edge = rounded ? 1 : 0;
        return new Rectangle(bounds.x + edge, bounds.y + top,
                bounds.width - 2 * edge, bounds.height - top - bottom);
    }

    private void positionMaterial(boolean restack) {
        int top = SwingUtilities.convertPoint(header, 0, header.getHeight(), window).y;
        int bottom = status != null && status.isShowing()
                ? window.getHeight() - SwingUtilities.convertPoint(status, 0, 0, window).y : 0;
        Rectangle area = body(window.getBounds(), top, bottom, rounded());
        if (area.isEmpty()) throw new IllegalStateException("Empty workbench backdrop");
        place(material, window, area, restack);
    }

    private void layoutShadow(boolean restack) {
        if (resizing || !visible() || !rounded()) {
            if (shadow != null) shadow.setVisible(false);
            return;
        }
        try {
            if (shadow == null) shadow = newLayer(true);
            var bounds = window.getBounds();
            var insets = border.getBorderInsets(shadow);
            bounds.setBounds(bounds.x - insets.left, bounds.y - insets.top,
                    bounds.width + insets.left + insets.right, bounds.height + insets.top + insets.bottom);
            place(shadow, active ? material : window, bounds, restack);
        } catch (RuntimeException | LinkageError error) {
            if (shadow != null) shadow.dispose();
            shadow = null;
            LoggerFactory.getLogger(getClass()).debug("Window shadow unavailable", error);
        }
    }

    // Dialog layers must be siblings of the dialog. Owning them directly would
    // put them above it, while unowned layers fall behind its owner on toFront().
    private Window newLayer(boolean isShadow) {
        var layer = new Window(window.getOwner(), window.getGraphicsConfiguration()) {
            @Override public void paint(Graphics graphics) {
                super.paint(graphics);
                if (isShadow) border.paintBorder(this, graphics, 0, 0, getWidth(), getHeight());
            }
        };
        layer.setName((window instanceof Dialog ? "dialog." : "workbench.") + (isShadow ? "shadow" : "material"));
        layer.setType(Window.Type.UTILITY);
        layer.setFocusableWindowState(false);
        layer.setAutoRequestFocus(false);
        layer.setBackground(new Color(0, 0, 0, isShadow ? 0 : 1));
        return layer;
    }

    // The material sits immediately below the frame and above the shadow.
    private void place(Window layer, Window above, Rectangle bounds, boolean restack) {
        var display = window.getGraphicsConfiguration().getDevice();
        if (layer.isShowing() && layer.getGraphicsConfiguration().getDevice() != display) {
            alignAcrossDisplays(layer, display, bounds);
        } else if (!bounds.equals(layer.getBounds())) layer.setBounds(bounds);
        // Moving and resizing keep the existing peer and z-order. Recheck styles
        // on release, activation, show, DPI or window-state changes.
        if (!restack && layer.isShowing()) return;
        if (!layer.isDisplayable()) layer.addNotify();
        HWND handle = new HWND(Native.getWindowPointer(layer));
        User32 user = User32.INSTANCE;
        int style = user.GetWindowLong(handle, GWL_EXSTYLE);
        if ((style & PASSIVE) != PASSIVE) user.SetWindowLong(handle, GWL_EXSTYLE, style | PASSIVE);
        if (!layer.isVisible()) layer.setVisible(true);
        if ((user.GetWindowLong(handle, GWL_EXSTYLE) & PASSIVE) != PASSIVE
                || !user.SetWindowPos(handle, new HWND(Native.getWindowPointer(above)), 0, 0, 0, 0,
                        SWP_NOACTIVATE | SWP_NOOWNERZORDER | SWP_NOMOVE | SWP_NOSIZE)) {
            throw new IllegalStateException("Cannot place a passive window behind the workbench");
        }
    }

    // AWT moves a layer using its old pixel size. Near a seam its center can
    // remain on the old monitor even after the frame has changed DPI.
    private static void alignAcrossDisplays(Window layer, GraphicsDevice display, Rectangle bounds) {
        var screen = WindowsCaptionDrag.Screen.of(display);
        var p = screen.physical(bounds.getLocation());
        int w = (int) Math.round(bounds.width * screen.scale());
        int h = (int) Math.round(bounds.height * screen.scale());
        var hwnd = new HWND(Native.getWindowPointer(layer));
        var rect = new RECT();
        for (int i = 0; i < 2; i++) {
            if (User32.INSTANCE.GetWindowRect(hwnd, rect) && rect.left == p.x && rect.top == p.y
                    && rect.right - rect.left == w && rect.bottom - rect.top == h) return;
            if (!User32.INSTANCE.SetWindowPos(hwnd, null, p.x, p.y, w, h,
                    SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOOWNERZORDER)) {
                throw new IllegalStateException("Cannot align workbench layer across displays");
            }
        }
    }

    @Override public void componentMoved(ComponentEvent e) { scheduleLayout(false); }
    @Override public void componentResized(ComponentEvent e) { scheduleLayout(!resizing); }
    @Override public void componentShown(ComponentEvent e) { scheduleLayout(); }
    @Override public void componentHidden(ComponentEvent e) {
        if (e.getComponent() == window) hideLayers();
        else scheduleLayout();
    }

    private void scheduleLayout() { scheduleLayout(true); }

    private void scheduleLayout(boolean restack) {
        restackPending |= restack;
        if (pending) return;
        pending = true;
        SwingUtilities.invokeLater(() -> {
            pending = false;
            boolean updateStack = restackPending;
            restackPending = false;
            layoutLayers(updateStack);
        });
    }

    private void layoutLayers(boolean updateStack) {
        if (!visible()) {
            hideLayers();
            return;
        }
        if (active) {
            try {
                positionMaterial(updateStack);
            } catch (RuntimeException | LinkageError error) {
                dispose();
                WindowsWindowBackdrop.restoreOpaque(window);
                ((RootPaneContainer) window).getRootPane().putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
                LoggerFactory.getLogger(getClass()).warn("Lost workbench backdrop", error);
            }
        }
        layoutShadow(updateStack);
    }

    private void hideLayers() {
        if (shadow != null) shadow.setVisible(false);
        if (material != null) material.setVisible(false);
    }

    private void dispose() {
        active = false;
        if (material != null) material.dispose();
        if (shadow != null) shadow.dispose();
        material = shadow = null;
    }
}
