package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatNativeWindowBorder;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.theme.GlassStyle;
import javax.swing.*;
import java.awt.Color;
import java.awt.Dialog;
import java.awt.GraphicsDevice;
import java.awt.Window;
import java.awt.event.*;
import org.slf4j.LoggerFactory;

/** One native material per window. All Swing state lives on the EDT. */
final class TerminalBackdrop {
    private final Window window;
    private final JRootPane root;
    private final MacWindowBackdrop mac = SystemInfo.isMacOS ? new MacWindowBackdrop() : null;
    private WindowsWorkbenchLayers layers;
    private final Timer restore = new Timer(120, event -> restoreSurface());
    private long revision;
    private boolean requested, light, layeredCapable, repaintPending, surfaceLost;

    TerminalBackdrop(Window window) {
        this.window = window;
        root = ((RootPaneContainer) window).getRootPane();
        restore.setRepeats(false);
        root.addPropertyChangeListener(WorkbenchGlass.STYLE, event -> {
            int previous = event.getOldValue() instanceof GlassStyle style ? style.strength() : GlassStyle.STANDARD;
            if (previous != WorkbenchGlass.strength(root)) scheduleRestore();
        });
        // Activating a window, leaving fullscreen and restoring a minimized peer can
        // all replace its native surface. Wait for the peer to settle, then rebind once.
        WindowAdapter lifecycle = new WindowAdapter() {
            @Override public void windowGainedFocus(WindowEvent e) { scheduleRestore(); }
            @Override public void windowLostFocus(WindowEvent e) {
                // Native modal dialogs (e.g. a plugin's file chooser) bypass SwingModalDialog.
                if (layers != null && requested && hasModalChild()) {
                    WindowsWorkbenchBorder.setOwnerBacking(root, true);
                }
            }
            @Override public void windowDeiconified(WindowEvent e) { recoverWindow(); }
            @Override public void windowStateChanged(WindowEvent e) { recoverWindow(); }
            @Override public void windowClosed(WindowEvent e) {
                restore.stop();
                revision++;
            }
        };
        window.addWindowFocusListener(lifecycle);
        window.addWindowListener(lifecycle);
        window.addWindowStateListener(lifecycle);
        if (SystemInfo.isWindows) {
            window.addPropertyChangeListener("graphicsConfiguration", event -> recoverWindow());
        }
        window.addComponentListener(new ComponentAdapter() {
            @Override public void componentShown(ComponentEvent e) { scheduleRestore(); }
            @Override public void componentHidden(ComponentEvent e) { restore.stop(); }
        });
    }

    private void scheduleRestore() {
        if (requested && window.isShowing() && !minimized()) restore.restart();
    }

    private boolean minimized() {
        return window instanceof JFrame frame && (frame.getExtendedState() & JFrame.ICONIFIED) != 0;
    }

    // Windows can replace the backing store while restoring straight into a maximized
    // frame. Redraw the gaps and rails too, even on a solid or compatibility frame.
    private void recoverWindow() {
        if (!SystemInfo.isWindows) {
            scheduleRestore();
            return;
        }
        if (minimized() || !window.isShowing()) {
            restore.stop();
            return;
        }
        surfaceLost = true;
        restore.restart();
        if (repaintPending) return;
        repaintPending = true;
        SwingUtilities.invokeLater(() -> {
            repaintPending = false;
            if (surfaceLost && window.isShowing() && !minimized()) redrawWindow();
        });
    }

    private void restoreSurface() {
        if (!window.isShowing() || minimized()) return;
        // A second pass after the final resize also covers peers that settle after
        // WINDOW_DEICONIFIED. Never recreate the workbench or its sessions.
        if (mac != null || layeredCapable) apply();
        if (surfaceLost) {
            surfaceLost = false;
            redrawWindow();
        }
    }

    private void redrawWindow() {
        window.validate();
        RepaintManager.currentManager(root).markCompletelyDirty(root);
        window.repaint();
    }

    static boolean supported() {
        return SystemInfo.isMacOS || SystemInfo.isWindows_10_orLater;
    }

    void prepare(boolean enabled) {
        if (WindowsFrameMode.useSolidFrame()) return;
        if (mac != null) {
            // JDK makes the Metal layer alpha-capable when creating a textured peer.
            root.putClientProperty("apple.awt.brushMetalLook", true);
        } else if (SystemInfo.isWindows_10_orLater && enabled && window.getGraphicsConfiguration()
                .getDevice().isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
            // Windows can't change the peer decoration after setVisible. Keep the FlatLaf
            // caption and resize handles instead of disposing windows with live sessions.
            try {
                if (SystemInfo.isWindows_11_orLater) WindowsWindowBackdrop.configurePainter(System.getProperties());
                setUndecorated(true);
                window.setBackground(new Color(0, true));
                root.setWindowDecorationStyle(window instanceof JFrame ? JRootPane.FRAME : JRootPane.PLAIN_DIALOG);
                if (FlatNativeWindowBorder.isSupported()) new WindowsFrameResizer(root);
                WindowsWindowCorners.install(window);
                layeredCapable = true;
                requested = true;
            } catch (RuntimeException | LinkageError unavailable) {
                root.setWindowDecorationStyle(JRootPane.NONE);
                window.setBackground(UIManager.getColor("Panel.background"));
                setUndecorated(false);
                LoggerFactory.getLogger(TerminalBackdrop.class).warn("Cannot create a translucent window", unavailable);
            }
        }
    }

    private void setUndecorated(boolean value) {
        if (window instanceof JFrame frame) frame.setUndecorated(value);
        else ((JDialog) window).setUndecorated(value);
    }

    void setWindowBars(JComponent header, JComponent status) {
        if (layeredCapable) {
            // FlatLaf's fallback square border would inset both the content and glass pane.
            if (root.getBorder() == null || root.getBorder() instanceof javax.swing.plaf.UIResource) {
                root.setBorder(BorderFactory.createEmptyBorder());
            }
            layers = new WindowsWorkbenchLayers(window, header, status);
            watchModalOwner(root, this::scheduleRestore);
        }
    }

    static void watchModalOwner(JRootPane root, Runnable restore) {
        root.addPropertyChangeListener(SwingModalDialog.OWNER_BLOCKED, event -> {
            // SwingModalDialog marks the owner before disabling it. On close it
            // clears the mark before hiding the child, too early to remove the backing.
            if (Boolean.TRUE.equals(event.getNewValue())) {
                if (WorkbenchGlass.active(root)) WindowsWorkbenchBorder.setOwnerBacking(root, true);
            } else {
                restore.run();
            }
        });
    }

    private boolean hasModalChild() {
        for (Window child : window.getOwnedWindows()) {
            if (child instanceof Dialog dialog && dialog.isModal() && dialog.isShowing()) return true;
        }
        return false;
    }

    void update(TerminalColorScheme scheme) {
        update(scheme.opacity() < 1, scheme.isLight());
    }

    void update(boolean enabled, boolean light) {
        if (mac == null && !layeredCapable) return;
        if (requested == enabled && (!enabled || (this.light == light && revision != 0))) return;
        if (!surfaceLost) restore.stop();
        requested = enabled;
        this.light = light;
        if (window.isDisplayable()) apply();
    }

    private void apply() {
        if (!window.isDisplayable() || minimized() || (requested && !window.isShowing())) return;
        long current = ++revision;
        if (!requested && mac != null) ready(current, false, null);
        try {
            int strength = WorkbenchGlass.strength(root);
            if (mac != null) {
                String title = window instanceof JFrame frame ? frame.getTitle() : ((JDialog) window).getTitle();
                mac.apply(title, requested, light, strength).whenComplete((active, error) ->
                        SwingUtilities.invokeLater(() -> ready(current, Boolean.TRUE.equals(active), error)));
            } else {
                boolean active = layeredCapable && (layers != null
                        ? layers.apply(requested, light, strength)
                        : WindowsWindowBackdrop.apply(window, requested, light, strength));
                if (active && Boolean.TRUE.equals(root.getClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE))) {
                    WindowsWindowCorners.afterComposition(root);
                }
                ready(current, active, null);
            }
        } catch (LinkageError | RuntimeException error) {
            ready(current, false, error);
        }
    }

    private void ready(long current, boolean active, Throwable error) {
        if (current != revision || !window.isDisplayable()) return;
        if (error != null) LoggerFactory.getLogger(TerminalBackdrop.class).warn("Terminal backdrop unavailable", error);
        if (layers != null) {
            // Only release the backing after apply() has restacked the material
            // and rebound its effect, or restored the opaque peer on failure.
            WindowsWorkbenchBorder.setOwnerBacking(root, active &&
                    (Boolean.TRUE.equals(root.getClientProperty(SwingModalDialog.OWNER_BLOCKED)) || hasModalChild()));
        }
        root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, active);
        window.repaint();
    }
}
