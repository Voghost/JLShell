package com.jlshell.ui.view;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.model.ConnectionFormData;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.service.LocalShellLauncher;
import com.jlshell.ui.swing.WorkbenchIcon;
import java.awt.BorderLayout;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.swing.*;
import javax.swing.event.DocumentListener;

/** Each protocol keeps its own draft. SSH credentials never enter these controls. */
final class ProtocolFields extends JPanel {
    private final ConnectionTypeBar.Choice choice;
    private final I18nService i18n;
    private final Map<String, JComboBox<String>> serial = new LinkedHashMap<>();
    private JTextField target, port, user, localUser, command;
    private JComboBox<String> devices;
    private JButton refresh;
    private boolean scanned;

    ProtocolFields(ConnectionTypeBar.Choice choice, ConnectionFormData form, I18nService i18n, DocumentListener changes) {
        this.choice = choice;
        this.i18n = i18n;
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setAlignmentX(LEFT_ALIGNMENT);
        setOpaque(false);
        String address = form == null ? "" : form.host();
        String login = form == null ? "" : form.username();
        Map<String, String> options = form == null ? Map.of() : form.options();
        switch (choice.type()) {
            case LOCAL_SHELL -> help("connection.dialog.local.help");
            case TELNET, RSH -> {
                boolean rsh = choice.type() == ConnectionType.RSH;
                address(i18n.get("connection.host"), i18n.get("connection.host.placeholder"), address,
                        form == null ? choice.type().defaultPort() : form.port(), changes);
                if (rsh) {
                    user = input("user", login, i18n.get("connection.rsh.sameUser"), changes);
                    localUser = input("localUser", options.get("localUser"), System.getProperty("user.name"), changes);
                    command = input("command", options.get("command"), "exec /bin/sh -i", changes);
                    row("connection.rsh.remoteUser", user);
                    row("connection.rsh.localUser", localUser);
                    row("connection.rsh.command", command);
                }
                help(rsh ? "connection.rsh.help" : "connection.telnet.help");
            }
            case WSL -> {
                target = input("distribution", address, i18n.get("connection.wsl.default"), changes);
                user = input("user", login, i18n.get("connection.user.default"), changes);
                row("connection.wsl.distribution", target);
                row("connection.username", user);
                help(java.io.File.separatorChar == '\\' ? "connection.wsl.help" : "connection.wsl.unavailable");
            }
            case SERIAL -> serial(address, options, changes);
            case EXTENSION -> {
                if (choice.extension() == null) {
                    add(ConnectionDialog.helpText(i18n.get("connection.extension.missing", options.getOrDefault("provider", ""))));
                    return;
                }
                var kind = choice.extension().kind();
                int number = kind.defaultPort() > 0 && form != null && form.port() > 0 ? form.port() : kind.defaultPort();
                address(kind.targetLabel(), kind.placeholder(), address, number, changes);
                if (kind.username()) {
                    user = input("user", login, i18n.get("connection.user.default"), changes);
                    row("connection.username", user);
                }
                if (!kind.help().isBlank()) add(ConnectionDialog.helpText(kind.help()));
            }
            case SSH -> throw new IllegalArgumentException();
        }
    }

    private void help(String key) {
        add(ConnectionDialog.helpText(i18n.get(key)));
    }

    private void row(String key, JComponent field) {
        add(ConnectionDialog.labelled(i18n.get(key), field, field));
    }

    private JTextField input(String key, String value, String hint, DocumentListener changes) {
        var field = new JTextField(value);
        field.setName("connection-" + choice.key() + "-" + key);
        field.putClientProperty("JTextField.placeholderText", hint);
        field.putClientProperty("jlshell.settingsControl", true);
        field.getDocument().addDocumentListener(changes);
        return field;
    }

    private void address(String label, String hint, String value, int number, DocumentListener changes) {
        target = input("target", value, hint, changes);
        target.putClientProperty("JTextField.leadingIcon", choice.icon());
        var line = new JPanel(new BorderLayout(16, 0));
        line.setOpaque(false);
        line.add(target);
        if (number != 0) {
            var right = new JPanel(new BorderLayout(8, 0));
            right.setOpaque(false);
            port = input("port", Integer.toString(number), "", changes);
            port.setColumns(5);
            var portLabel = new JLabel(i18n.get("connection.port"));
            portLabel.setLabelFor(port);
            right.add(portLabel, BorderLayout.WEST);
            right.add(port);
            line.add(right, BorderLayout.EAST);
        }
        add(ConnectionDialog.labelled(label, line, target));
    }

    private void serial(String address, Map<String, String> options, DocumentListener changes) {
        devices = new JComboBox<>();
        devices.setName("connection-SERIAL-device");
        devices.setEditor(new javax.swing.plaf.basic.BasicComboBoxEditor());
        devices.setEditable(true);
        devices.putClientProperty("jlshell.settingsControl", true);
        // Use the combo editor's document for typed paths even before the user presses Enter.
        target = (JTextField) devices.getEditor().getEditorComponent();
        target.putClientProperty("JTextField.placeholderText", i18n.get("connection.serial.placeholder"));
        devices.setSelectedItem(address);
        target.getDocument().addDocumentListener(changes);
        refresh = new JButton(new WorkbenchIcon(WorkbenchIcon.Kind.REFRESH));
        refresh.setToolTipText(i18n.get("connection.serial.refresh"));
        refresh.getAccessibleContext().setAccessibleName(refresh.getToolTipText());
        refresh.putClientProperty("JButton.buttonType", "borderless");
        refresh.addActionListener(event -> scan());
        var line = new JPanel(new BorderLayout(8, 0));
        line.setOpaque(false);
        line.add(devices);
        line.add(refresh, BorderLayout.EAST);
        add(ConnectionDialog.labelled(i18n.get("connection.serial.device"), line, devices));
        setting("baudRate", options, "115200", "9600", "19200", "38400", "57600", "115200", "230400", "460800", "921600");
        setting("dataBits", options, "8", "5", "6", "7", "8");
        setting("stopBits", options, "1", "1", "1.5", "2");
        var parity = setting("parity", options, "none", "none", "odd", "even", "mark", "space");
        ConnectionDialog.labels(parity, key -> i18n.get("connection.serial.parity." + key));
        var baud = serial.get("baudRate");
        baud.setEditor(new javax.swing.plaf.basic.BasicComboBoxEditor());
        baud.setEditable(true);
        baud.setSelectedItem(options.getOrDefault("baudRate", "115200"));
        ((JTextField) baud.getEditor().getEditorComponent()).getDocument().addDocumentListener(changes);
        help("connection.serial.help");
    }

    private JComboBox<String> setting(String key, Map<String, String> options, String fallback, String... values) {
        var combo = new JComboBox<>(values);
        combo.setName("connection-SERIAL-" + key);
        combo.putClientProperty("jlshell.settingsControl", true);
        combo.setSelectedItem(options.getOrDefault(key, fallback));
        serial.put(key, combo);
        row("connection.serial." + key, combo);
        return combo;
    }

    void onSelected() {
        if (devices != null && !scanned) scan();
    }

    private void scan() {
        scanned = true;
        refresh.setEnabled(false);
        CompletableFuture.supplyAsync(LocalShellLauncher::serialPorts).whenCompleteAsync((ports, error) -> {
            refresh.setEnabled(true);
            refresh.setToolTipText(i18n.get(error == null ? "connection.serial.refresh" : "connection.serial.unavailable"));
            if (error != null) return;
            String current = devices.getEditor().getItem().toString();
            devices.setModel(new DefaultComboBoxModel<>(ports.toArray(String[]::new)));
            devices.setSelectedItem(current);
        }, SwingUtilities::invokeLater);
    }

    private boolean networkHost() {
        return choice.type() == ConnectionType.TELNET || choice.type() == ConnectionType.RSH;
    }

    String address() {
        if (devices != null) return devices.getEditor().getItem().toString().strip();
        if (target == null) return "";
        return networkHost() ? ConnectionHostInput.bareHost(target.getText()) : target.getText().strip();
    }

    int port() {
        if (port == null) return 0;
        try { return Integer.parseInt(port.getText().strip()); }
        catch (NumberFormatException error) { return -1; }
    }

    String username() { return user == null ? "" : user.getText().strip(); }

    Map<String, String> options() {
        if (choice.extension() != null) return choice.extension().options();
        if (command != null) return Map.of("command", command.getText().strip(), "localUser", localUser.getText().strip());
        var options = new LinkedHashMap<String, String>();
        serial.forEach((key, combo) -> options.put(key, (combo.isEditable()
                ? combo.getEditor().getItem() : combo.getSelectedItem()).toString().strip()));
        return options;
    }

    boolean validInput() {
        if (choice.type() == ConnectionType.LOCAL_SHELL) return true;
        if (target == null) return false;
        boolean invalidHost = networkHost() && !target.getText().isBlank() && address().isEmpty();
        target.putClientProperty("JComponent.outline", invalidHost ? "error" : null);
        if (networkHost()) target.setToolTipText(invalidHost ? i18n.get("connection.host.separatePort") : null);
        if (port != null) {
            boolean invalid = port() <= 0 || port() > 65535;
            port.putClientProperty("JComponent.outline", invalid ? "error" : null);
            port.setToolTipText(invalid ? i18n.get("testConnection.invalidPort") : null);
            if (invalid) return false;
        }
        if (devices != null) {
            int baud;
            try { baud = Integer.parseInt(options().get("baudRate")); }
            catch (NumberFormatException invalid) { baud = -1; }
            serial.get("baudRate").putClientProperty("JComponent.outline", baud < 1 ? "error" : null);
            if (baud < 1) return false;
        }
        return choice.type() == ConnectionType.WSL || !address().isEmpty();
    }
}
