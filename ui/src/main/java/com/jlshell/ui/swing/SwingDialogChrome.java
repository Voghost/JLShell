package com.jlshell.ui.swing;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.beans.PropertyChangeListener;
import java.util.function.Consumer;

/** 参考 IDEA DialogHeader：主题化标题区域，保留系统窗口操作与拖动。 */
final class SwingDialogChrome {
    private static final String PREVIEW_STYLE = "jlshell.filePreview.dialogStyle";
    private SwingDialogChrome() {}

    static JPanel glassContent() {
        return new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                WorkbenchGlass.paintFrame(this, g, false);
                if (hasWindowLayers(this) && WorkbenchGlass.active(getRootPane())) {
                    WindowsWorkbenchBorder.paintDialogMargins(g, getWidth(), getHeight());
                }
            }

            @Override protected void paintChildren(Graphics g) {
                super.paintChildren(g);
                // Preferences owns its glass pane for blocking input during Apply.
                if (hasWindowLayers(this)) {
                    WindowsWorkbenchBorder.paintOwnerBacking(this, g);
                    WindowsWorkbenchBorder.paintOutline(g, getWidth(), getHeight(), Frame.NORMAL, false);
                }
            }
        };
    }

    private static boolean hasWindowLayers(JComponent component) {
        var root = component.getRootPane();
        return SystemInfo.isWindows && root != null && root.getClientProperty(WindowsWorkbenchLayers.class) != null;
    }

    static void configurePreview(JDialog dialog) {
        // Preview providers can pass their own child dialogs through the same host chrome.
        dialog.getRootPane().putClientProperty(PREVIEW_STYLE, (Consumer<JDialog>) SwingDialogChrome::configurePreview);
        configureForm(dialog);
        IdeaFormStyle.applyTree(dialog.getContentPane());
    }

    /** Keep the header on the frame material and adapt the whole form, including its footer. */
    static Container configureForm(JDialog dialog) {
        Container body = dialog.getContentPane();
        if (dialog.getOwner() instanceof RootPaneContainer host && !dialog.isDisplayable()
                && host.getRootPane().getClientProperty(WorkbenchGlass.STYLE) != null
                && body instanceof JComponent page) {
            followOwner(dialog, host.getRootPane(), page);
        } else configure(dialog);
        return body;
    }

    private static void followOwner(JDialog dialog, JRootPane owner, JComponent page) {
        var backdrop = new TerminalBackdrop(dialog);
        backdrop.prepare(Boolean.TRUE.equals(owner.getClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE)));
        WorkbenchGlass.setStyle(dialog.getRootPane(), WorkbenchGlass.style(owner));
        dialog.setContentPane(glassContent());
        dialog.add(page, BorderLayout.CENTER);
        PluginGlass.attach(page);
        var header = configure(dialog);
        backdrop.setWindowBars(header, null);
        Runnable refresh = () -> {
            WorkbenchGlass.setStyle(dialog.getRootPane(), WorkbenchGlass.style(owner));
            backdrop.update(WorkbenchGlass.active(owner), !com.formdev.flatlaf.FlatLaf.isLafDark());
        };
        PropertyChangeListener changed = event -> refresh.run();
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowOpened(WindowEvent e) {
                owner.addPropertyChangeListener(WorkbenchGlass.STYLE, changed);
                owner.addPropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, changed);
                owner.addPropertyChangeListener("UI", changed);
                refresh.run();
            }
            @Override public void windowClosed(WindowEvent e) {
                owner.removePropertyChangeListener(WorkbenchGlass.STYLE, changed);
                owner.removePropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, changed);
                owner.removePropertyChangeListener("UI", changed);
                PluginGlass.detach(page);
            }
        });
    }

    static void refreshPreviews() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isDisplayable()
                    && dialog.getRootPane().getClientProperty(PREVIEW_STYLE) != null) {
                SwingTheme.update(dialog);
                IdeaFormStyle.applyTree(dialog.getContentPane());
                dialog.revalidate();
                dialog.repaint();
            }
        }
    }

    static JPanel configure(JDialog dialog) {
        JRootPane pane = dialog.getRootPane();
        pane.putClientProperty(FlatClientProperties.FULL_WINDOW_CONTENT, true);
        pane.putClientProperty(FlatClientProperties.TITLE_BAR_SHOW_TITLE, false);
        pane.putClientProperty(FlatClientProperties.TITLE_BAR_SHOW_ICON, false);
        if (SystemInfo.isMacOS) {
            pane.putClientProperty("apple.awt.fullWindowContent", true);
            pane.putClientProperty("apple.awt.transparentTitleBar", true);
            pane.putClientProperty("apple.awt.windowTitleVisible", false);
        }
        JPanel header = new JPanel(new BorderLayout(8, 0)) {
            protected void paintComponent(Graphics g) {
                if (hasWindowLayers(this)) {
                    WorkbenchGlass.paintSolidBar(this, g, true);
                } else if (pane.getClientProperty(WorkbenchGlass.STYLE) != null) {
                    WorkbenchGlass.paintFrame(this, g, true);
                } else {
                    g.setColor(SwingTheme.color("frame"));
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
            }
        };
        header.setName("dialog.header");
        header.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        header.setPreferredSize(new Dimension(0, 34));
        JLabel title = new JLabel(dialog.getTitle());
        title.setName("dialog.title");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        title.putClientProperty("html.disable", true);
        title.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 16));
        title.putClientProperty(FlatClientProperties.COMPONENT_TITLE_BAR_CAPTION, true);
        JPanel buttons = WindowHeaderSupport.buttonsPlaceholder(SystemInfo.isMacOS ? "mac" : "win", 12);
        header.add(title, BorderLayout.CENTER);
        header.add(buttons, SystemInfo.isMacOS ? BorderLayout.WEST : BorderLayout.EAST);
        if (!SystemInfo.isMacOS) pane.putClientProperty(FlatClientProperties.TITLE_BAR_HEIGHT, 34);
        WindowHeaderSupport.installDragSupport(dialog, header);
        if (SystemInfo.isWindows && dialog.isUndecorated()) {
            hideDuplicateCaption(pane);
            pane.addPropertyChangeListener("UI", event -> hideDuplicateCaption(pane));
        }
        dialog.add(header, BorderLayout.NORTH);
        return header;
    }

    // FlatLaf 3.5 applies TITLE_BAR_SHOW_TITLE only to FRAME. In a PLAIN_DIALOG
    // its title is still visible next to Close, in addition to our own header.
    private static void hideDuplicateCaption(JRootPane pane) {
        if (pane.getWindowDecorationStyle() != JRootPane.PLAIN_DIALOG) return;
        for (Component component : pane.getLayeredPane().getComponents()) {
            if (component instanceof com.formdev.flatlaf.ui.FlatTitlePane caption) {
                for (Component child : caption.getComponents()) {
                    if (child instanceof JLabel) child.setVisible(false);
                }
            }
        }
    }

    static Window owner() {
        Window active = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        // A non-focusable combo popup can briefly leave no active window on macOS.
        // Follow ownership to the visible dialog instead of falling back to its disabled frame.
        while (active instanceof JWindow) active = active.getOwner();
        if (active != null && active.isShowing()) return visibleDialogOwner(active);
        for (Frame frame : Frame.getFrames())
            if (frame.isShowing() && frame.getTitle().contains("JLShell")) return visibleDialogOwner(frame);
        return null;
    }

    private static Window visibleDialogOwner(Window window) {
        Window[] children = window.getOwnedWindows();
        for (int i = children.length - 1; i >= 0; i--)
            if (children[i] instanceof JDialog && children[i].isShowing()) return visibleDialogOwner(children[i]);
        return window;
    }
}
