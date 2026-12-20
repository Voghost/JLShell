package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatFileChooserUI;
import com.jlshell.sftp.model.RemoteFileType;

import javax.swing.*;
import javax.swing.filechooser.FileView;
import javax.swing.plaf.ComponentUI;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.io.File;

/** One delegate for host and plugin choosers. JFileChooser retains its filters, actions and result handling. */
public final class WorkbenchFileChooserUI extends FlatFileChooserUI {
    private final HierarchyListener attach = this::attachDialog;
    private final BasicFileView icons = new BasicFileView() {
        @Override public Icon getIcon(File file) {
            if (file == null) return SftpFileIcon.FILE;
            Icon icon = getCachedIcon(file);
            if (icon == null) {
                icon = SftpFileIcon.of(file.getName(), file.isDirectory() ? RemoteFileType.DIRECTORY : RemoteFileType.FILE);
                cacheIcon(file, icon);
            }
            return icon;
        }
    };

    public static ComponentUI createUI(JComponent component) {
        return new WorkbenchFileChooserUI((JFileChooser) component);
    }

    private WorkbenchFileChooserUI(JFileChooser chooser) { super(chooser); }

    @Override public FileView getFileView(JFileChooser chooser) { return icons; }

    @Override public void clearIconCache() { icons.clearIconCache(); }

    @Override public Dimension getPreferredSize(JComponent component) {
        var size = super.getPreferredSize(component);
        return new Dimension(Math.max(size.width, 680), Math.max(size.height, 440));
    }

    @Override public void installComponents(JFileChooser chooser) {
        upFolderIcon = new FileActionIcon("up");
        homeFolderIcon = new FileActionIcon("home");
        newFolderIcon = new WorkbenchIcon(WorkbenchIcon.Kind.ADD);
        super.installComponents(chooser);
        chooser.setOpaque(false);
        chooser.setBorder(BorderFactory.createEmptyBorder(12, 18, 12, 18));
        style(chooser, getApproveButton(chooser));
        chooser.addHierarchyListener(attach);
    }

    @Override public void uninstallComponents(JFileChooser chooser) {
        chooser.removeHierarchyListener(attach);
        super.uninstallComponents(chooser);
    }

    // JFileChooser adds itself to its dialog just before pack(). Leave embedded pickers alone.
    private void attachDialog(HierarchyEvent event) {
        if ((event.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) == 0) return;
        var chooser = getFileChooser();
        if (SwingUtilities.getWindowAncestor(chooser) instanceof JDialog dialog && !dialog.isDisplayable()
                && chooser.getParent() == dialog.getContentPane() && chooser.getParent().getComponentCount() == 1
                && dialog.getContentPane().getLayout() instanceof BorderLayout
                && dialog.getRootPane().getClientProperty("jlshell.fileDialog") == null) {
            dialog.getRootPane().putClientProperty("jlshell.fileDialog", true);
            SwingDialogChrome.configureForm(dialog);
        }
    }

    private static void style(Container parent, JButton approve) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JButton button && button.getText() != null && !button.getText().isBlank()) {
                WorkbenchControls.action(button, button == approve);
                button.putClientProperty("jlshell.settingsControl", true);
                IdeaFormStyle.apply(button);
            } else if (child instanceof JComboBox<?> combo) {
                // Preserve Metal's directory model and renderer, including indentation.
                combo.putClientProperty("JComboBox.isTableCellEditor", Boolean.FALSE);
                combo.putClientProperty("FlatLaf.style", "arc: 12; padding: 5,8,5,8");
            } else if (child instanceof JTextField field) {
                IdeaFormStyle.apply(field);
            } else if (child instanceof JScrollPane scroll) {
                scroll.putClientProperty("FlatLaf.style", "arc: 14; focusWidth: 0");
                scroll.setViewportBorder(BorderFactory.createEmptyBorder(5, 6, 5, 6));
                scroll.getVerticalScrollBar().setUnitIncrement(26);
                if (scroll.getViewport().getView() instanceof JList<?> list) {
                    list.setFixedCellHeight(Math.max(26, list.getFontMetrics(list.getFont()).getHeight() + 8));
                    list.putClientProperty("FlatLaf.style", "selectionArc: 10; selectionInsets: 1,2,1,2");
                }
            } else if (child instanceof JPanel panel) {
                panel.setOpaque(false);
                style(panel, approve);
            }
        }
    }
}
