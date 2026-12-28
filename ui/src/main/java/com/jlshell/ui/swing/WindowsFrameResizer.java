package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatWindowResizer;
import java.awt.Rectangle;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import javax.swing.JRootPane;

/** FlatLaf still owns hit testing, cursor capture, DPI and minimum size calculations. */
final class WindowsFrameResizer extends FlatWindowResizer.WindowResizer {
    private final JRootPane root;
    private boolean resizing;
    private final WindowAdapter cancel = new WindowAdapter() {
        @Override public void windowDeactivated(WindowEvent event) { endResizing(); }
    };

    WindowsFrameResizer(JRootPane root) {
        super(root);
        this.root = root;
    }

    @Override protected void setWindowBounds(Rectangle bounds) {
        if (!resizing) {
            resizing = true;
            window.addWindowListener(cancel);
            WindowsWorkbenchLayers.resizing(root, true);
        }
        int width = window.getWidth(), height = window.getHeight();
        window.setBounds(bounds);
        if (!window.isOpaque() && (width != window.getWidth() || height != window.getHeight())) {
            // A resized layered window starts with an empty ARGB buffer. A pending child
            // repaint can publish that buffer before COMPONENT_RESIZED reaches the EDT.
            // Include the whole top-level window in that same batch, at its new size.
            window.validate();
            window.repaint();
        }
    }

    @Override protected void endResizing() {
        super.endResizing();
        if (resizing) {
            finish();
            if (window.isShowing()) {
                window.validate();
                doLayout();
                root.repaint();
            }
        }
    }

    @Override public void windowStateChanged(WindowEvent event) {
        super.windowStateChanged(event);
        if (!isWindowResizable()) endResizing();
    }

    @Override protected void removeNotify() {
        if (resizing) {
            super.endResizing();
            finish();
        }
        super.removeNotify();
    }

    private void finish() {
        resizing = false;
        window.removeWindowListener(cancel);
        WindowsWorkbenchLayers.resizing(root, false);
    }
}
