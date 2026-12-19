package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatNativeWindowBorder;
import com.formdev.flatlaf.ui.FlatWindowResizer;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import javax.swing.*;
import java.awt.Color;
import java.awt.GraphicsDevice;
import org.slf4j.LoggerFactory;

/** The native compositor supplies the backdrop. Only the terminal can reveal it. EDT only. */
final class TerminalBackdrop {
    private final JFrame frame;
    private final MacWindowBackdrop mac = SystemInfo.isMacOS ? new MacWindowBackdrop() : null;
    private long revision;
    private boolean requested;

    TerminalBackdrop(JFrame frame) { this.frame = frame; }

    static boolean supported() {
        return SystemInfo.isMacOS || SystemInfo.isWindows_10_orLater;
    }

    void prepare(boolean enabled) {
        if (mac != null) {
            // JDK makes the Metal layer alpha-capable when creating a textured peer.
            frame.getRootPane().putClientProperty("apple.awt.brushMetalLook", true);
        } else if (SystemInfo.isWindows_10_orLater && enabled && frame.getGraphicsConfiguration()
                .getDevice().isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
            // Windows can't change the peer decoration after setVisible. Keep the FlatLaf
            // caption and resize handles instead of disposing windows with live sessions.
            try {
                frame.setUndecorated(true);
                frame.setBackground(new Color(0, true));
                frame.getRootPane().setWindowDecorationStyle(JRootPane.FRAME);
                if (FlatNativeWindowBorder.isSupported()) new FlatWindowResizer.WindowResizer(frame.getRootPane());
            } catch (RuntimeException | LinkageError unavailable) {
                frame.getRootPane().setWindowDecorationStyle(JRootPane.NONE);
                frame.setBackground(javax.swing.UIManager.getColor("Panel.background"));
                frame.setUndecorated(false);
                LoggerFactory.getLogger(TerminalBackdrop.class).warn("Cannot create a translucent window", unavailable);
            }
        }
    }

    void update(TerminalColorScheme scheme) {
        boolean enabled = scheme.opacity() < 1;
        if (!supported() || !frame.isDisplayable() || (!requested && !enabled)) return;
        requested = enabled;
        long current = ++revision;
        if (!enabled) ready(current, false, null);
        try {
            if (mac != null) {
                mac.apply(frame.getTitle(), enabled, scheme.isLight()).whenComplete((active, error) ->
                        SwingUtilities.invokeLater(() -> ready(current, Boolean.TRUE.equals(active), error)));
            } else {
                ready(current, WindowsWindowBackdrop.apply(frame, enabled, scheme.isLight()), null);
            }
        } catch (LinkageError | RuntimeException error) {
            ready(current, false, error);
        }
    }

    private void ready(long current, boolean active, Throwable error) {
        if (current != revision || !frame.isDisplayable()) return;
        if (error != null) LoggerFactory.getLogger(TerminalBackdrop.class).warn("Terminal backdrop unavailable", error);
        frame.getRootPane().putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, active);
        frame.repaint();
    }
}
