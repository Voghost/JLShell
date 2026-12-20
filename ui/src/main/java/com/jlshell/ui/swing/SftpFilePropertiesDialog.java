package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.util.Map;
import javax.swing.*;
import javax.swing.text.JTextComponent;

/** Selectable metadata from the directory listing, with no extra SSH request. */
final class SftpFilePropertiesDialog extends JDialog {
    SftpFilePropertiesDialog(Component parent, I18nService i18n, boolean remote, Map<String, String> values, Icon icon) {
        super(SwingUtilities.getWindowAncestor(parent), i18n.get("sftp.properties") + " · "
                + i18n.get(remote ? "sftp.remote" : "sftp.local"), Dialog.ModalityType.MODELESS);
        setName("sftp.properties.dialog");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel body = new JPanel(new BorderLayout(0, 14));
        body.setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints cell = new GridBagConstraints();
        cell.anchor = GridBagConstraints.NORTHWEST;
        cell.gridy = 0;
        for (var entry : values.entrySet()) {
            String key = entry.getKey();
            cell.gridx = 0;
            cell.weightx = 0;
            cell.fill = GridBagConstraints.NONE;
            cell.insets = new Insets(7, 0, 3, 14);
            JLabel label = new JLabel(i18n.get("sftp." + key));
            label.putClientProperty("JLShell.secondaryForeground", true);
            form.add(label, cell);

            cell.gridx = 1;
            cell.weightx = 1;
            cell.fill = GridBagConstraints.HORIZONTAL;
            cell.insets = new Insets(3, 0, 3, 0);
            JTextComponent field;
            if ("path".equals(key)) {
                JTextArea path = new JTextArea(entry.getValue(), 2, 32);
                path.setLineWrap(true);
                path.setFont(label.getFont());
                path.setMargin(new Insets(4, 6, 4, 6));
                form.add(new JScrollPane(path, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER), cell);
                field = path;
            } else {
                field = new JTextField(entry.getValue(), 32);
                if ("name".equals(key)) field.putClientProperty("JTextField.leadingIcon", icon);
                form.add(field, cell);
            }
            field.setName("sftp.properties." + key);
            field.setEditable(false);
            field.setCaretPosition(0);
            label.setLabelFor(field);
            cell.gridy++;
        }
        body.add(form, BorderLayout.NORTH);

        JButton copy = new JButton(i18n.get("sftp.copyPath"));
        copy.setName("sftp.properties.copyPath");
        copy.addActionListener(event -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(values.get("path")), null));
        JButton close = new JButton(i18n.get("dialog.close"));
        close.addActionListener(event -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(copy);
        buttons.add(close);
        body.add(buttons, BorderLayout.SOUTH);
        add(body);
        SwingDialogChrome.configureForm(this);
        IdeaFormStyle.applyTree(body);

        getRootPane().setDefaultButton(close);
        getRootPane().registerKeyboardAction(event -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setMinimumSize(new Dimension(340, getHeight()));
        setLocationRelativeTo(parent);
    }
}
