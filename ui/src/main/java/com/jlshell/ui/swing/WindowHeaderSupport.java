package com.jlshell.ui.swing;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.ui.FlatNativeWindowBorder;
import com.formdev.flatlaf.util.SystemInfo;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.function.Function;

/** Shared caption hit testing and control spacing for integrated window headers. */
final class WindowHeaderSupport {
    private WindowHeaderSupport() {}

    static JPanel buttonsPlaceholder(String platform, int gap) {
        JPanel placeholder = new JPanel() {
            @Override public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                return new Dimension(size.width > 0 ? size.width + gap : 0, size.height);
            }
        };
        placeholder.setName("window.buttonsPlaceholder." + platform);
        placeholder.setOpaque(false);
        placeholder.putClientProperty(FlatClientProperties.FULL_WINDOW_CONTENT_BUTTONS_PLACEHOLDER, platform + " horizontal");
        return placeholder;
    }

    static boolean usesNativeMacTitleBar(Window window) {
        return SystemInfo.isMacOS && window instanceof RootPaneContainer root
                && Boolean.TRUE.equals(root.getRootPane().getClientProperty("apple.awt.fullWindowContent"))
                && !(window instanceof Frame frame && frame.isUndecorated())
                && !(window instanceof Dialog dialog && dialog.isUndecorated());
    }

    // A decorated Win32 peer can repaint its own non-client area over the integrated
    // header on menu activation. Use one opaque client area, including the resize edges.
    static void installSolidFrame(Window window) {
        if (window.isDisplayable()) return;
        JRootPane root = ((RootPaneContainer) window).getRootPane();
        if (root.getClientProperty(WindowsFrameMode.class) != null) return;
        if (window instanceof JFrame frame) frame.setUndecorated(true);
        else ((JDialog) window).setUndecorated(true);
        root.setWindowDecorationStyle(window instanceof JFrame ? JRootPane.FRAME : JRootPane.PLAIN_DIALOG);
        // FlatLaf installs both automatically only if its native library is unavailable.
        if (FlatNativeWindowBorder.isSupported()) {
            new WindowsFrameResizer(root);
            LookAndFeel.installBorder(root, "RootPane.border");
            root.addPropertyChangeListener("UI", e -> LookAndFeel.installBorder(root, "RootPane.border"));
        }
        root.putClientProperty(WindowsFrameMode.class, Boolean.TRUE);
        // A rounded HWND does not require a translucent frame or a native caption.
        WindowsWindowCorners.install(window);
    }

    static void installDragSupport(Window window, JComponent header) {
        if (WindowsFrameMode.useSolidFrame()) installSolidFrame(window);
        else WindowsWindowCorners.install(window);
        // Returning null lets FlatLaf inspect children: toolbar buttons keep their mouse input,
        // while empty header space is a native caption (HTCAPTION on Windows).
        header.putClientProperty(FlatClientProperties.COMPONENT_TITLE_BAR_CAPTION,
                (Function<Point, Boolean>) point -> null);
        // AppKit moves decorated full-content windows even though Swing also receives drag events.
        if (usesNativeMacTitleBar(window) || (SystemInfo.isWindows && FlatNativeWindowBorder.isSupported()
                && !(window instanceof Frame f && f.isUndecorated())
                && !(window instanceof Dialog d && d.isUndecorated()))) return;
        // Native caption messages bypass Swing. Keep this mouse listener for restricted desktops.
        if (window instanceof JFrame frame) WindowsSnapSupport.install(frame, header);
        MouseAdapter movement = new MouseAdapter() {
            private Point screenPoint;
            private WindowsCaptionDrag drag;

            @Override public void mousePressed(MouseEvent event) {
                if (!SwingUtilities.isLeftMouseButton(event)) return;
                screenPoint = event.getLocationOnScreen();
                drag = null;
                if (SystemInfo.isWindows_10_orLater && window.isShowing()) {
                    try {
                        drag = WindowsCaptionDrag.begin(window, SwingUtilities.convertPoint(header, event.getPoint(), window));
                    } catch (RuntimeException | LinkageError unavailable) {
                        // Keep Swing movement available on restricted desktops.
                    }
                }
            }

            @Override public void mouseDragged(MouseEvent event) {
                if (screenPoint == null) return;
                Point next = event.getLocationOnScreen();
                if (window instanceof JFrame frame && frame.getExtendedState() != JFrame.NORMAL) {
                    if (!SystemInfo.isWindows_10_orLater || frame.getExtendedState() != Frame.MAXIMIZED_BOTH
                            || !frame.isResizable() || frame.getGraphicsConfiguration().getDevice().getFullScreenWindow() == frame
                            || screenPoint.distance(next) < java.awt.dnd.DragSource.getDragThreshold()) return;
                    // Fallback if native caption handling was unavailable. Keep the grab point under the pointer.
                    double fraction = (screenPoint.x - frame.getX()) / (double) frame.getWidth();
                    int y = screenPoint.y - frame.getY();
                    frame.setExtendedState(Frame.NORMAL);
                    drag = null;
                    screenPoint = next;
                    EventQueue.invokeLater(() -> {
                        if (frame.isShowing() && frame.getExtendedState() == Frame.NORMAL) {
                            var pointer = screenPoint == null ? next : screenPoint;
                            frame.setLocation(pointer.x - (int) Math.round(frame.getWidth() * fraction), pointer.y - y);
                        }
                    });
                    return;
                }
                if (drag != null) {
                    if (!drag.move(next)) drag = null;
                } else if (!next.equals(screenPoint)) {
                    window.setLocation(window.getX() + next.x - screenPoint.x, window.getY() + next.y - screenPoint.y);
                }
                screenPoint = next;
            }

            @Override public void mouseReleased(MouseEvent event) {
                screenPoint = null;
                drag = null;
            }
        };
        header.addMouseListener(movement); header.addMouseMotionListener(movement);
    }
}
