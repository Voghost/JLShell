package com.jlshell.preview;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.util.function.Consumer;
import javax.swing.*;

final class PreviewDialog {
    private PreviewDialog() {}

    static int show(Component parent, Object message, String title, int type, String... options) {
        var root = SwingUtilities.getRootPane(parent);
        if (root == null || !(root.getClientProperty("jlshell.filePreview.dialogStyle") instanceof Consumer<?> style)) {
            return JOptionPane.showOptionDialog(parent, message, title, JOptionPane.DEFAULT_OPTION, type,
                    null, options, options[options.length - 1]);
        }

        var pane = new JOptionPane(message, type, JOptionPane.DEFAULT_OPTION, null, options, options[options.length - 1]);
        var dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), title, Dialog.ModalityType.DOCUMENT_MODAL);
        dialog.add(pane, BorderLayout.CENTER);
        applyStyle(style, dialog);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        pane.addPropertyChangeListener(JOptionPane.VALUE_PROPERTY, event -> {
            if (pane.getValue() != JOptionPane.UNINITIALIZED_VALUE) dialog.dispose();
        });
        dialog.getRootPane().registerKeyboardAction(event -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(pane::selectInitialValue);
        try { dialog.setVisible(true); }
        finally { dialog.dispose(); }
        for (int index = 0; index < options.length; index++) {
            if (options[index].equals(pane.getValue())) return index;
        }
        return JOptionPane.CLOSED_OPTION;
    }

    @SuppressWarnings("unchecked")
    private static void applyStyle(Consumer<?> style, JDialog dialog) {
        ((Consumer<JDialog>) style).accept(dialog);
    }
}
