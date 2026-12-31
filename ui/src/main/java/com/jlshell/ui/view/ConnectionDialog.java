package com.jlshell.ui.view;

import com.jlshell.core.model.*;
import com.jlshell.core.security.CredentialPayload;
import com.jlshell.data.entity.AuthenticationType;
import com.jlshell.data.entity.VaultEncryptionMode;
import com.jlshell.ui.dialog.VaultManagerDialog;
import com.jlshell.ui.model.*;
import com.jlshell.ui.service.ConnectionShareService;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.service.VaultService;
import com.jlshell.ui.support.ExceptionMessages;
import com.jlshell.ui.swing.ConnectionIcons;
import com.jlshell.ui.swing.SwingFormDialog;
import com.jlshell.ui.swing.SwingTheme;
import com.jlshell.ui.swing.WorkbenchIcon;
import com.jlshell.ui.theme.ThemeService;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Native connection identity, authentication, options and connection-test form. */
public final class ConnectionDialog {
    private ConnectionDialog() {}
    @FunctionalInterface public interface ConnectionTester { CompletableFuture<String> test(ConnectionTestContext context); }
    public record ConnectionTestContext(ConnectionRequest request, String connectionId, String projectId, String displayName) {}

    public static Optional<ConnectionFormData> show(Object owner, I18nService i18n, ThemeService themes, ConnectionFormData initial,
            List<ProjectProfile> projects, List<FolderProfile> folders, VaultService vault, ConnectionTester tester, int timeout) {
        return Optional.ofNullable(SwingFormDialog.await(showAsync(owner, i18n, themes, initial, projects, folders, vault, tester, timeout)));
    }

    public static CompletableFuture<ConnectionFormData> showAsync(Object owner, I18nService i18n, ThemeService themes, ConnectionFormData initial,
            List<ProjectProfile> projects, List<FolderProfile> folders, VaultService vault, ConnectionTester tester, int timeout) {
        return showAsync(owner, i18n, themes, initial, projects, folders, vault, tester, timeout, new ConnectionExtensions(null, i18n));
    }

    static CompletableFuture<ConnectionFormData> showAsync(Object owner, I18nService i18n, ThemeService themes, ConnectionFormData initial,
            List<ProjectProfile> projects, List<FolderProfile> folders, VaultService vault, ConnectionTester tester, int timeout,
            ConnectionExtensions extensions) {
        var contributions = extensions.entries();
        return SwingFormDialog.showAsync(i18n.get(initial.id() == null ? "dialog.connection.create" : "dialog.connection.edit"),
                "jlshell.connection", i18n, themes, () -> {
                    Editor editor = new Editor(initial, projects, folders, vault, tester, timeout, i18n, themes, extensions, contributions);
                    return new SwingFormDialog.Form<>(editor, editor::submit);
                }, contributions.isEmpty() ? 800 : 960, 704);
    }

    private static JPanel panel(LayoutManager layout) {
        var panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    static JPanel helpText(String value) {
        var text = new JTextArea(value);
        text.setFont(UIManager.getFont("Label.font"));
        text.setPreferredSize(new Dimension(0, text.getFontMetrics(text.getFont()).getHeight() * 4));
        text.setEditable(false);
        text.setFocusable(false);
        text.setOpaque(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setBorder(BorderFactory.createEmptyBorder());
        text.setForeground(SwingTheme.color("secondary"));
        text.putClientProperty("JLShell.secondaryForeground", true);
        text.putClientProperty("jlshell.ideaForm", false);
        var icon = new JLabel(new WorkbenchIcon(WorkbenchIcon.Kind.INFO));
        icon.setVerticalAlignment(SwingConstants.TOP);
        var row = panel(new BorderLayout(8, 0));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, 0));
        row.add(icon, BorderLayout.WEST);
        row.add(text);
        return row;
    }
    static JPanel labelled(String caption, JComponent control, JComponent target) {
        JPanel row = new JPanel(new BorderLayout(16, 0)) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        row.setOpaque(false);
        JLabel label = new JLabel(caption);
        label.putClientProperty("html.disable", true);
        label.setPreferredSize(new Dimension(128, 30));
        label.setLabelFor(target);
        if (target instanceof JTextArea) label.setVerticalAlignment(SwingConstants.TOP);
        row.add(label, BorderLayout.WEST);
        row.add(control);
        row.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, 0));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    static final class Editor extends JPanel implements AutoCloseable {
        private final ConnectionFormData initial;
        private final I18nService i18n;
        private final ThemeService themes;
        private final VaultService vault;
        private final ConnectionTester tester;
        private final List<ProjectProfile> projects;
        private final int timeout;
        private final ConnectionTypeBar type;
        private final ConnectionExtensions extensions;
        private final Map<ConnectionTypeBar.Choice, ProtocolFields> fields = new LinkedHashMap<>();
        private final JButton paste;
        private final JTextField name = new JTextField();
        private final ConnectionTagEditor tags;
        private final JComboBox<String> icon;
        private final JTextField host = new JTextField() {
            @Override public void paste() {
                super.paste();
                normalizeHost();
            }
        };
        private final JTextField port = new JTextField(), user = new JTextField(), keyPath = new JTextField(), remote = new JTextField();
        private final JPasswordField password = new JPasswordField(), passphrase = new JPasswordField();
        private final JComboBox<AuthenticationType> auth = new JComboBox<>(AuthenticationType.values());
        private final JComboBox<HostKeyVerificationMode> hostKey = new JComboBox<>(HostKeyVerificationMode.values());
        private final JComboBox<ProjectProfile> project;
        private final JComboBox<FolderProfile> folder;
        private final JComboBox<VaultEntryProfile> credentials = new JComboBox<>();
        private final VaultEntryProfile none;
        private final JTextArea description = new JTextArea(4, 30);
        private final JCheckBox favorite;
        private final JLabel result = new JLabel(" ");
        private final JTabbedPane tabs = new JTabbedPane();
        private final JButton test;
        private final Component sshPage;
        private final List<JPanel> sshRows = new ArrayList<>();
        private final JPanel passwordRow, keyRow, passphraseRow;
        private String vaultId, keyContent;
        private long vaultRevision, listRevision;
        private boolean closed, updating, loading, testing;

        Editor(ConnectionFormData initial, List<ProjectProfile> projects, List<FolderProfile> folders,
               VaultService vault, ConnectionTester tester, int timeout, I18nService i18n, ThemeService themes, ConnectionExtensions extensions,
               List<ConnectionExtensions.Entry> contributions) {
            super(new BorderLayout(0, 12));
            this.extensions = extensions;
            this.initial = initial; this.projects = projects; this.vault = vault; this.tester = tester;
            this.timeout = timeout; this.i18n = i18n; this.themes = themes;
            setName("dialog.content");
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
            name.setName("connection-name"); host.setName("connection-host"); port.setName("connection-port"); user.setName("connection-user");
            auth.setName("connection-auth"); credentials.setName("connection-vault");
            password.setName("connection-password"); keyPath.setName("connection-key-path"); passphrase.setName("connection-key-passphrase");
            labels(auth, value -> i18n.get("connection.auth." + value.name()));
            labels(hostKey, value -> i18n.get("connection.hostKey." + value.name()));
            var projectOptions = new ArrayList<ProjectProfile>();
            projectOptions.add(new ProjectProfile(null, i18n.get("project.label.default"), null)); projectOptions.addAll(projects);
            project = new JComboBox<>(projectOptions.toArray(ProjectProfile[]::new)); labels(project, ProjectProfile::name);
            selectProject(initial.projectId());
            var folderOptions = new ArrayList<FolderProfile>();
            folderOptions.add(new FolderProfile(null, i18n.get("folder.none"), null, null, 0)); folderOptions.addAll(folders);
            folder = new JComboBox<>(folderOptions.toArray(FolderProfile[]::new)); labels(folder, FolderProfile::name);
            folderOptions.stream().filter(value -> Objects.equals(value.id(), initial.folderId())).findFirst().ifPresent(folder::setSelectedItem);
            none = new VaultEntryProfile(null, i18n.get("vault.select.none"), AuthenticationType.PASSWORD, VaultEncryptionMode.SYSTEM, null, null);
            credentials.addItem(none);
            labels(credentials, value -> value.name() + (value.id() == null ? "" : " · " + i18n.get("connection.auth." + value.authenticationType().name())));
            host.putClientProperty("JTextField.leadingIcon", new WorkbenchIcon(WorkbenchIcon.Kind.SERVER));
            user.putClientProperty("JTextField.leadingIcon", new WorkbenchIcon(WorkbenchIcon.Kind.USER));
            icon = ConnectionIcons.selector(initial.iconKey(), i18n);
            icon.setName("connection-icon");
            tags = new ConnectionTagEditor(i18n, initial.tags());
            var identity = panel(new BorderLayout(16, 12));
            identity.add(identityField("connection.displayName", name));
            var iconField = identityField("connection.icon", icon);
            iconField.setPreferredSize(new Dimension(Math.max(196, iconField.getPreferredSize().width),
                    iconField.getPreferredSize().height));
            identity.add(iconField, BorderLayout.EAST);
            identity.add(tags, BorderLayout.SOUTH);
            type = new ConnectionTypeBar(i18n, initial, contributions, choice -> {
                tabs.setSelectedIndex(0);
                result.setText(" ");
                result.setIcon(null);
                updateNameIcon();
                updateAuth();
            });
            var header = panel(new BorderLayout(0, 12));
            header.add(identity);
            header.add(type, BorderLayout.SOUTH);
            add(header, BorderLayout.NORTH);
            JPanel general = vertical(), options = vertical(), ssh = vertical();
            var changes = new DocumentListener() {
                public void insertUpdate(DocumentEvent event) { updateValidation(); }
                public void removeUpdate(DocumentEvent event) { updateValidation(); }
                public void changedUpdate(DocumentEvent event) { updateValidation(); }
            };
            for (var choice : type.choices()) {
                if (choice.type() == ConnectionType.SSH) continue;
                var form = new ProtocolFields(choice, choice == type.selected() ? initial : null, i18n, changes);
                fields.put(choice, form);
                general.add(form);
            }
            JPanel address = panel(new BorderLayout(16, 0)); address.add(host);
            JPanel portArea = panel(new BorderLayout(8, 0));
            var portLabel = new JLabel(i18n.get("connection.port"));
            portLabel.setLabelFor(port);
            portArea.add(portLabel, BorderLayout.WEST);
            port.setColumns(5); portArea.add(port); address.add(portArea, BorderLayout.EAST);
            sshRows.add(field("connection.host", address, host));
            var separator = panel(new BorderLayout());
            separator.setBorder(BorderFactory.createEmptyBorder(8, 0, 8, 0));
            separator.setAlignmentX(LEFT_ALIGNMENT);
            separator.add(new JSeparator());
            separator.setMaximumSize(new Dimension(Integer.MAX_VALUE, separator.getPreferredSize().height));
            sshRows.add(separator);
            sshRows.add(field("connection.authType", auth));
            sshRows.add(field("connection.username", user));
            JButton manage = new JButton(i18n.get("connection.vaultManage")); manage.setName("connection-manage-vault");
            JPanel vaultRow = panel(new BorderLayout(8, 0)); vaultRow.add(credentials); vaultRow.add(manage, BorderLayout.EAST);
            sshRows.add(field("connection.vaultEntry", vaultRow, credentials));
            passwordRow = field("connection.password", password); keyRow = field("connection.privateKey", keyPath); passphraseRow = field("connection.passphrase", passphrase);
            sshRows.add(passwordRow); sshRows.add(keyRow); sshRows.add(passphraseRow);
            sshRows.forEach(general::add);
            options.add(field("project.field.name", project)); options.add(field("folder.field.name", folder));
            JPanel remoteRow = field("connection.remotePath", remote); sshRows.add(remoteRow); options.add(remoteRow);
            description.setLineWrap(true); description.setWrapStyleWord(true);
            options.add(field("connection.description", new JScrollPane(description), description));
            favorite = new JCheckBox(i18n.get("dialog.connection.favorite")); options.add(field("", favorite));
            ssh.add(field("connection.hostKeyMode", hostKey));
            ssh.add(helpText(i18n.get("connection.dialog.ssh.help")));
            tabs.setOpaque(false);
            tabs.setBackground(new Color(0, true));
            tabs.putClientProperty("FlatLaf.style", "tabHeight: 32; tabInsets: 0,12,0,12; tabAreaInsets: 0,0,4,0;"
                    + "showTabSeparators: false; tabArc: 12; selectedInsets: 0,0,0,4; tabsOpaque: true;"
                    + "selectedBackground: fade($Component.focusColor,18%); focusColor: fade($Component.focusColor,25%);"
                    + "tabSelectionHeight: 0; contentSeparatorHeight: 0");
            addTab("connection.dialog.tab.general", WorkbenchIcon.Kind.SETTINGS, general);
            addTab("connection.dialog.tab.options", WorkbenchIcon.Kind.FOLDER, options);
            addTab("connection.dialog.tab.sshSsl", WorkbenchIcon.Kind.SSH, ssh);
            sshPage = tabs.getComponentAt(2);
            add(tabs);
            test = new JButton(i18n.get("action.testConnection"), new WorkbenchIcon(WorkbenchIcon.Kind.RUN));
            test.setName("connection-test");
            paste = new JButton(i18n.get("connection.share.pasteButton"));
            paste.setVisible(initial.id() == null);
            paste.putClientProperty("JButton.buttonType", "borderless");
            for (var control : List.of(name, icon, host, port, auth, user, credentials, manage, password, keyPath,
                    passphrase, project, folder, remote, hostKey, test)) {
                control.putClientProperty("jlshell.settingsControl", true);
            }
            var actions = panel(new BorderLayout(12, 0));
            actions.add(test, BorderLayout.WEST);
            result.putClientProperty("html.disable", true);
            result.addPropertyChangeListener("text", event -> {
                // 测试结果可能包含来自服务器的文本，不交给 Swing 的 HTML 渲染器。
                String text = result.getText();
                result.setToolTipText(text == null || text.isBlank() ? null : " " + text);
            });
            actions.add(result);
            actions.add(paste, BorderLayout.EAST);
            add(actions, BorderLayout.SOUTH);
            fill(initial);
            updateNameIcon();
            icon.addActionListener(event -> updateNameIcon());
            vaultId = initial.vaultEntryId(); keyContent = initial.keyContent();
            auth.addActionListener(event -> updateAuth());
            credentials.addActionListener(event -> { if (!updating) loadVault(); });
            project.addActionListener(event -> reloadVault(null));
            manage.addActionListener(event -> VaultManagerDialog.show(null, vault, i18n, themes, projectId(), projects, null)
                    .whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> { if (!closed) reloadVault(vaultId); })));
            paste.addActionListener(event -> showPasteShareAsync(i18n).thenAccept(value -> { if (!closed && value != null) { fill(value); selectManual(); } }));
            test.addActionListener(event -> test());
            for (JTextField field : List.of(name, host, port, user)) field.getDocument().addDocumentListener(changes);
            host.setToolTipText(i18n.get("connection.host.input"));
            host.putClientProperty("JTextField.placeholderText", i18n.get("connection.host.placeholder"));
            host.addFocusListener(new FocusAdapter() {
                @Override public void focusLost(FocusEvent event) {
                    if (!event.isTemporary()) normalizeHost();
                }
            });
            addHierarchyListener(event -> {
                if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0 || !isShowing()) return;
                updateValidation();
            });
            updateAuth(); reloadVault(initial.vaultEntryId());
        }

        @Override public void addNotify() {
            super.addNotify();
            Window window = SwingUtilities.getWindowAncestor(this);
            if (initial.id() != null || !(window instanceof JDialog dialog)) return;
            // The peer may still be waiting for activation when SHOWING_CHANGED fires.
            // Let AWT choose the initial field as the window gains focus. Later focus
            // changes restore the last control, including after a vault dialog closes.
            dialog.setFocusTraversalPolicy(new LayoutFocusTraversalPolicy() {
                @Override public Component getInitialComponent(Window owner) {
                    return sshSelected() && tabs.getSelectedIndex() == 0 ? host : name;
                }
            });
        }

        private void addTab(String key, WorkbenchIcon.Kind icon, JPanel content) {
            var page = new JScrollPane(content, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
            page.setBorder(BorderFactory.createEmptyBorder());
            page.setOpaque(false);
            page.getViewport().setOpaque(false);
            page.getVerticalScrollBar().setUnitIncrement(16);
            tabs.addTab(i18n.get(key), new WorkbenchIcon(icon), page);
        }
        private void updateNameIcon() {
            String key = ConnectionIcons.selectedKey(icon);
            name.putClientProperty("JTextField.leadingIcon", key.isBlank() && !sshSelected()
                    ? type.selected().icon() : ConnectionIcons.icon(key, null));
        }

        private JPanel identityField(String key, JComponent field) {
            var group = panel(new BorderLayout(0, 8));
            var label = new JLabel(i18n.get(key));
            label.setFont(label.getFont().deriveFont(Font.BOLD));
            label.setLabelFor(field);
            group.add(label, BorderLayout.NORTH);
            group.add(field);
            return group;
        }
        private JPanel field(String key, JComponent control) {
            return field(key, control, control);
        }
        private JPanel field(String key, JComponent control, JComponent target) {
            return labelled(key.isEmpty() ? "" : i18n.get(key), control, target);
        }
        private static JPanel vertical() {
            JPanel panel = new JPanel() {
                @Override public Dimension getPreferredSize() {
                    return new Dimension(0, super.getPreferredSize().height);
                }
            };
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.setOpaque(false);
            panel.setBorder(BorderFactory.createEmptyBorder(8, 0, 4, 0));
            return panel;
        }
        private String projectId() { return project.getSelectedItem() instanceof ProjectProfile value ? value.id() : null; }
        private void selectProject(String id) {
            for (int index = 0; index < project.getItemCount(); index++) if (Objects.equals(project.getItemAt(index).id(), id)) project.setSelectedIndex(index);
        }
        private void fill(ConnectionFormData form) {
            name.setText(form.displayName());
            boolean ssh = form.connectionType() == ConnectionType.SSH;
            host.setText(ssh ? form.host() : "");
            port.setText(ssh ? String.valueOf(form.port()) : "22");
            user.setText(ssh ? form.username() : ""); auth.setSelectedItem(form.authenticationType()); password.setText(form.password()); keyPath.setText(form.privateKeyPath());
            passphrase.setText(form.passphrase()); hostKey.setSelectedItem(form.hostKeyVerificationMode()); remote.setText(form.defaultRemotePath());
            description.setText(form.description()); favorite.setSelected(form.favorite());
        }
        private boolean sshSelected() { return type.selected().type() == ConnectionType.SSH; }

        private void updateAuth() {
            boolean ssh = sshSelected(), key = auth.getSelectedItem() == AuthenticationType.PRIVATE_KEY;
            sshRows.forEach(row -> row.setVisible(ssh));
            fields.forEach((choice, form) -> form.setVisible(choice == type.selected()));
            if (!ssh) fields.get(type.selected()).onSelected();
            paste.setVisible(ssh && initial.id() == null);
            passwordRow.setVisible(ssh && !key); keyRow.setVisible(ssh && key); passphraseRow.setVisible(ssh && key);
            auth.setEnabled(vaultId == null && !loading); password.setEnabled(vaultId == null && !key && !loading);
            keyPath.setEnabled(vaultId == null && key && !loading); passphrase.setEnabled(vaultId == null && key && !loading);
            if (!ssh && tabs.indexOfComponent(sshPage) >= 0) tabs.remove(sshPage);
            if (ssh && tabs.indexOfComponent(sshPage) < 0) {
                tabs.addTab(i18n.get("connection.dialog.tab.sshSsl"), new WorkbenchIcon(WorkbenchIcon.Kind.SSH), sshPage);
            }
            test.setVisible(ssh);
            test.setEnabled(!testing && !loading && tester != null);
            updateValidation(); revalidate(); repaint();
        }
        private boolean validPort() {
            try {
                int number = Integer.parseInt(port.getText().isBlank() ? "22" : port.getText().strip());
                return number > 0 && number <= 65535;
            } catch (NumberFormatException invalid) { return false; }
        }
        private boolean valid() {
            return sshSelected() ? validPort() && !ConnectionHostInput.normalize(host.getText()).isEmpty() && !user.getText().isBlank()
                    : fields.get(type.selected()).validInput();
        }
        private void updateValidation() {
            if (closed || (!sshSelected() && !fields.containsKey(type.selected()))) return;
            boolean invalidHost = !host.getText().isBlank() && ConnectionHostInput.normalize(host.getText()).isEmpty();
            host.putClientProperty("JComponent.outline", invalidHost ? "error" : null);
            boolean invalidPort = !validPort();
            port.putClientProperty("JComponent.outline", invalidPort ? "error" : null);
            port.setToolTipText(invalidPort ? i18n.get("testConnection.invalidPort") : null);
            JRootPane root = getRootPane();
            if (root != null && root.getDefaultButton() != null) root.getDefaultButton().setEnabled(valid() && (!sshSelected() || !loading));
        }
        private String normalizeHost() {
            String normalized = ConnectionHostInput.normalize(host.getText());
            if (!normalized.isEmpty() && !normalized.equals(host.getText())) host.setText(normalized);
            return normalized;
        }
        private void selectManual() {
            vaultRevision++; vaultId = null; keyContent = null; loading = false;
            updating = true; credentials.setSelectedItem(none); updating = false; updateAuth();
        }
        private void reloadVault(String selected) {
            if (vault == null) return;
            long revision = ++listRevision;
            String id = projectId();
            CompletableFuture.supplyAsync(() -> vault.listByProject(id)).whenComplete((entries, error) -> SwingUtilities.invokeLater(() -> {
                if (closed || revision != listRevision) return;
                if (error != null) { showResult(ExceptionMessages.userMessage(error), false); return; }
                updating = true;
                credentials.removeAllItems(); credentials.addItem(none); entries.forEach(credentials::addItem);
                entries.stream().filter(entry -> Objects.equals(entry.id(), selected)).findFirst().ifPresent(credentials::setSelectedItem);
                updating = false;
                if (selected != null) loadVault(); else selectManual();
            }));
        }
        private void loadVault() {
            VaultEntryProfile entry = (VaultEntryProfile) credentials.getSelectedItem();
            if (entry == null || entry.id() == null) { selectManual(); return; }
            long revision = ++vaultRevision; loading = true; updateAuth();
            CompletableFuture<Boolean> unlocked;
            if (entry.encryptionMode() == VaultEncryptionMode.CUSTOM && !vault.getKeyService().isUnlocked()) {
                unlocked = new VaultManagerDialog.PasswordDialog(null, i18n, themes, i18n.get("vault.unlock.title"), false).showAsync()
                        .thenApplyAsync(secret -> {
                            if (secret == null) return false;
                            try { return vault.getKeyService().unlock(secret); }
                            finally { Arrays.fill(secret, '\0'); }
                        });
            } else unlocked = CompletableFuture.completedFuture(true);
            unlocked.thenApplyAsync(available -> available ? vault.loadForm(entry.id()) : null)
                    .whenComplete((form, error) -> SwingUtilities.invokeLater(() -> {
                        if (closed || revision != vaultRevision) return;
                        loading = false;
                        if (error != null || form == null) {
                            selectManual();
                            showResult(error == null ? i18n.get("vault.unlock.failed") : ExceptionMessages.userMessage(error), false); return;
                        }
                        vaultId = entry.id(); keyContent = form.keyContent(); auth.setSelectedItem(form.authenticationType());
                        password.setText(Objects.toString(form.password(), "")); keyPath.setText(Objects.toString(form.privateKeyPath(), ""));
                        passphrase.setText(Objects.toString(form.passphrase(), "")); updateAuth();
                    }));
        }
        ConnectionFormData submit() {
            if ((sshSelected() && loading) || !valid()) return null;
            FolderProfile selectedFolder = (FolderProfile) folder.getSelectedItem();
            String folderId = selectedFolder == null ? null : selectedFolder.id();
            String title = name.getText().strip();
            if (!sshSelected()) {
                var choice = type.selected();
                var form = fields.get(choice);
                if (choice.extension() != null) {
                    try {
                        extensions.validate(choice.extension(), form.address(), form.port(), form.username());
                    } catch (RuntimeException | LinkageError error) {
                        showResult(ExceptionMessages.userMessage(error), false);
                        return null;
                    }
                }
                if (title.isEmpty()) title = choice.type() == ConnectionType.LOCAL_SHELL ? i18n.get("connection.type.localShell")
                        : form.address().isEmpty() ? choice.label() : form.address();
                return new ConnectionFormData(initial.id(), title, form.address(), form.port(), form.username(),
                        null, "", "", "", HostKeyVerificationMode.STRICT, description.getText(), null, favorite.isSelected(),
                        projectId(), choice.type(), folderId, null, null, tags.tags(), ConnectionIcons.selectedKey(icon), form.options());
            }
            String address = normalizeHost();
            int sshPort = port.getText().isBlank() ? 22 : Integer.parseInt(port.getText().strip());
            return new ConnectionFormData(initial.id(), title.isEmpty() ? address : title, address, sshPort,
                    user.getText(), (AuthenticationType) auth.getSelectedItem(), secret(password), keyPath.getText(), secret(passphrase),
                    (HostKeyVerificationMode) hostKey.getSelectedItem(), description.getText(), remote.getText(), favorite.isSelected(),
                    projectId(), ConnectionType.SSH, folderId, vaultId, keyContent, tags.tags(), ConnectionIcons.selectedKey(icon));
        }
        private void showResult(String text, boolean success) {
            result.setIcon(new WorkbenchIcon(success ? WorkbenchIcon.Kind.CHECK : WorkbenchIcon.Kind.INFO));
            result.setForeground(success ? SwingTheme.color("green") : UIManager.getColor("Label.foreground"));
            result.setText(text);
        }
        private void test() {
            if (!sshSelected()) return;
            ConnectionFormData form = submit();
            if (form == null || tester == null || testing) {
                showResult(i18n.get(validPort() ? "testConnection.fillFields" : "testConnection.invalidPort"), false);
                return;
            }
            if (form.vaultEntryId() == null && (form.authenticationType() == AuthenticationType.PASSWORD ? form.password().isEmpty() : form.privateKeyPath().isBlank())) {
                showResult(i18n.get("testConnection.fillFields"), false); return;
            }
            testing = true; updateAuth();
            result.setIcon(null);
            result.setForeground(SwingTheme.color("secondary"));
            result.setText(i18n.get("testConnection.testing"));
            CompletableFuture.supplyAsync(() -> {
                ConnectionRequest request = form.vaultEntryId() == null ? buildTestRequest(form.displayName(), form.host().strip(), form.port(), form.username().strip(),
                        form.authenticationType(), form.password(), form.privateKeyPath().strip(), form.passphrase(), form.hostKeyVerificationMode(), timeout)
                        : new ConnectionRequest(form.displayName(), new ConnectionTarget(form.host().strip(), form.port(), form.username().strip(), Duration.ofSeconds(timeout), null),
                                form.authenticationType() == AuthenticationType.PASSWORD ? AuthenticationMethod.PASSWORD : AuthenticationMethod.PRIVATE_KEY,
                                vault.toCredentialPayload(form.vaultEntryId()), form.hostKeyVerificationMode());
                return new ConnectionTestContext(request, initial.id(), form.projectId(), form.displayName());
            }).thenCompose(context -> {
                try { return tester.test(context).whenComplete((value, error) -> context.request().credential().clear()); }
                catch (RuntimeException | Error error) { context.request().credential().clear(); throw error; }
            }).whenComplete((message, error) -> SwingUtilities.invokeLater(() -> {
                if (closed) return;
                testing = false; updateAuth();
                if (!sshSelected()) return;
                showResult(error == null ? Objects.toString(message, i18n.get("testConnection.success"))
                        : i18n.get("testConnection.failed", ExceptionMessages.userMessage(error)), error == null);
            }));
        }
        @Override public void close() {
            closed = true; vaultRevision++; listRevision++; password.setText(""); passphrase.setText(""); keyContent = null;
        }
    }

    public static Optional<ConnectionFormData> showPasteShareDialog(Object owner, I18nService i18n, ThemeService themes) {
        return Optional.ofNullable(SwingFormDialog.await(showPasteShareAsync(i18n)));
    }
    public static CompletableFuture<ConnectionFormData> showPasteShareAsync(I18nService i18n) {
        return SwingFormDialog.showAsync(i18n.get("connection.share.pasteTitle"), "jlshell.connection.share", i18n, () -> {
            JTextArea share = new JTextArea(8, 48); share.setLineWrap(true); share.setWrapStyleWord(true);
            try {
                String text = Objects.toString(Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor), "");
                if (new ConnectionShareService().isShareText(text)) share.setText(text);
            } catch (Exception ignored) { /* Clipboard contents may not be text. */ }
            JPasswordField code = new JPasswordField();
            code.putClientProperty("JTextField.placeholderText", i18n.get("connection.share.code"));
            JLabel error = new JLabel(" ");
            JPanel body = panel(new BorderLayout(0, 8)); body.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
            body.add(new JScrollPane(share));
            JPanel footer = panel(new BorderLayout(0, 6)); footer.add(code); footer.add(error, BorderLayout.SOUTH); body.add(footer, BorderLayout.SOUTH);
            return new SwingFormDialog.Form<>(body, () -> {
                char[] secret = code.getPassword();
                try {
                    var shares = new ConnectionShareService();
                    String text = share.getText().strip();
                    if (!shares.isShareText(text)) { error.setText(i18n.get("connection.share.invalidText")); return null; }
                    if (shares.requiresShareCode(text) && secret.length == 0) { error.setText(i18n.get("connection.share.importCodeHeader")); return null; }
                    ConnectionFormData result = shares.requiresShareCode(text) ? shares.importShareText(text, secret, null) : shares.importShareText(text, null);
                    share.setText(""); code.setText(""); return result;
                } catch (RuntimeException failure) { error.setText(ExceptionMessages.userMessage(failure)); return null; }
                finally { Arrays.fill(secret, '\0'); }
            }, i18n.get("connection.share.fillButton"));
        }, 620, 380);
    }
    static <T> void labels(JComboBox<T> combo, java.util.function.Function<T, String> text) {
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                @SuppressWarnings("unchecked") T item = (T) value;
                return super.getListCellRendererComponent(list, item == null ? "" : text.apply(item), index, selected, focus);
            }
        });
    }
    private static String secret(JPasswordField field) {
        char[] value = field.getPassword();
        try { return new String(value); } finally { Arrays.fill(value, '\0'); }
    }
    private static ConnectionRequest buildTestRequest(String displayName, String host, int port, String username, AuthenticationType authType,
            String password, String keyPath, String passphrase, HostKeyVerificationMode mode, int timeout) {
        char[] secret = (authType == AuthenticationType.PASSWORD ? password : passphrase).toCharArray();
        try {
            CredentialPayload credential = authType == AuthenticationType.PASSWORD ? CredentialPayload.forPassword(secret) : CredentialPayload.forPrivateKey(Path.of(keyPath), secret);
            return new ConnectionRequest(displayName, new ConnectionTarget(host, port, username, Duration.ofSeconds(timeout), null),
                    authType == AuthenticationType.PASSWORD ? AuthenticationMethod.PASSWORD : AuthenticationMethod.PRIVATE_KEY, credential, mode);
        } finally { Arrays.fill(secret, '\0'); }
    }
}
