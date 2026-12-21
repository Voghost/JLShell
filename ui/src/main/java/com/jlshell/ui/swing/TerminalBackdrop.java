package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatNativeWindowBorder;
import com.formdev.flatlaf.ui.FlatWindowResizer;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.theme.GlassStyle;
import javax.swing.*;
import java.awt.Color;
import java.awt.GraphicsDevice;
import java.awt.Window;
import java.awt.event.*;
import org.slf4j.LoggerFactory;

/** One native material per window. All Swing state lives on the EDT. */
final class TerminalBackdrop {
    private final Window window;
    private final JRootPane root;
    private final MacWindowBackdrop mac = SystemInfo.isMacOS ? new MacWindowBackdrop() : null;
    private final Timer restore = new Timer(120, event -> apply());
    private long revision;
    private boolean requested, light, layeredCapable, rounded;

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
            @Override public void windowDeiconified(WindowEvent e) { scheduleRestore(); }
            @Override public void windowStateChanged(WindowEvent e) { scheduleRestore(); }
            @Override public void windowClosed(WindowEvent e) {
                restore.stop();
                revision++;
            }
        };
        window.addWindowFocusListener(lifecycle);
        window.addWindowListener(lifecycle);
        window.addWindowStateListener(lifecycle);
        window.addComponentListener(new ComponentAdapter() {
            @Override public void componentShown(ComponentEvent e) { scheduleRestore(); }
            @Override public void componentResized(ComponentEvent e) {
                if (layeredCapable && requested && window.isShowing()
                        && rounded != WindowsWindowCorners.rounded(window)) apply();
            }
            @Override public void componentHidden(ComponentEvent e) { restore.stop(); }
        });
    }

    private void scheduleRestore() {
        if (requested && window.isShowing()) restore.restart();
    }

    static boolean supported() {
        return SystemInfo.isMacOS || SystemInfo.isWindows_10_orLater;
    }

    void prepare(boolean enabled) {
        if (mac != null) {
            // JDK makes the Metal layer alpha-capable when creating a textured peer.
            root.putClientProperty("apple.awt.brushMetalLook", true);
        } else if (SystemInfo.isWindows_10_orLater && enabled && window.getGraphicsConfiguration()
                .getDevice().isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
            // Windows can't change the peer decoration after setVisible. Keep the FlatLaf
            // caption and resize handles instead of disposing windows with live sessions.
            try {
                setUndecorated(true);
                window.setBackground(new Color(0, true));
                root.setWindowDecorationStyle(window instanceof JFrame ? JRootPane.FRAME : JRootPane.PLAIN_DIALOG);
                if (FlatNativeWindowBorder.isSupported()) new FlatWindowResizer.WindowResizer(root);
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

    void update(TerminalColorScheme scheme) {
        update(scheme.opacity() < 1, scheme.isLight());
    }

    void update(boolean enabled, boolean light) {
        if (!supported() || (requested == enabled && (!enabled || (this.light == light && revision != 0)))) return;
        restore.stop();
        requested = enabled;
        this.light = light;
        if (window.isDisplayable()) apply();
    }

    private void apply() {
        if (!window.isDisplayable() || (requested && !window.isShowing())) return;
        long current = ++revision;
        if (!requested && mac != null) ready(current, false, null);
        try {
            int strength = WorkbenchGlass.strength(root);
            if (mac != null) {
                String title = window instanceof JFrame frame ? frame.getTitle() : ((JDialog) window).getTitle();
                mac.apply(title, requested, light, strength).whenComplete((active, error) ->
                        SwingUtilities.invokeLater(() -> ready(current, Boolean.TRUE.equals(active), error)));
            } else {
                rounded = WindowsWindowCorners.rounded(window);
                boolean active = layeredCapable && WindowsWindowBackdrop.apply(window, requested, rounded, light, strength);
                root.putClientProperty(WorkbenchGlass.REGIONAL, active && rounded);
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
        root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, active);
        window.repaint();
    }
}
