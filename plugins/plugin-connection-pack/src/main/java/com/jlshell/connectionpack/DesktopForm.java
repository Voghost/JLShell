package com.jlshell.connectionpack;

import java.awt.*;
import javax.swing.*;

/** Small, scrollable sign-in forms shared by the remote desktop tabs. */
public final class DesktopForm {
    private final JPanel fields = new JPanel(new GridBagLayout());
    private final GridBagConstraints cell = new GridBagConstraints();

    public DesktopForm(String title) {
        cell.gridx = 0;
        cell.anchor = GridBagConstraints.WEST;
        cell.fill = GridBagConstraints.HORIZONTAL;
        var heading = new JLabel(title);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, heading.getFont().getSize2D() + 4));
        row(heading, 16);
    }

    public DesktopForm field(String name, JComponent input) {
        var label = new JLabel(name);
        label.setLabelFor(input);
        row(label, 4);
        return row(input, 12);
    }

    public DesktopForm row(JComponent component, int gap) {
        cell.insets = new Insets(0, 0, gap, 0);
        fields.add(component, cell);
        return this;
    }

    public JScrollPane build(JButton connect, JLabel status) {
        connect.putClientProperty("FlatLaf.style", "background: $Button.default.background; foreground: $Button.default.foreground");
        row(connect, 16);
        if (status != null) row(status, 0);
        return centered(fields);
    }

    public static JScrollPane centered(JPanel panel) {
        var center = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(20, 18, 20, 18));
        center.add(panel);
        var scroll = new JScrollPane(center);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(14);
        return scroll;
    }
}
