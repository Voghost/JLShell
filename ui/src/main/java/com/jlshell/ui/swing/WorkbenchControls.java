package com.jlshell.ui.swing;

import java.awt.Color;
import java.awt.Insets;
import javax.swing.*;

/** Shared by the workbench and preferences. Keep FlatLaf's disabled, hover and focus painting. */
final class WorkbenchControls {
    private WorkbenchControls() {}

    static void search(JTextField field, String placeholder) {
        field.putClientProperty("JTextField.placeholderText", placeholder);
        field.putClientProperty("JTextField.showClearButton", true);
        field.putClientProperty("JTextField.leadingIcon", new WorkbenchIcon(WorkbenchIcon.Kind.SEARCH));
        field.putClientProperty("JComponent.roundRect", true);
        field.setMargin(new Insets(5, 10, 5, 10));
    }

    static void action(JButton button, boolean primary) {
        button.putClientProperty("JButton.buttonType", "roundRect");
        if (primary) {
            button.putClientProperty("JLShell.primaryAction", true);
            button.setBackground(UIManager.getColor("Component.focusColor"));
            button.setForeground(Color.WHITE);
        }
    }
}
