package com.jlshell.connectionpack.files;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/** A tab owns exactly one client. All directory and transfer operations are serialized off the EDT. */
public final class FilesView extends JPanel implements AutoCloseable {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final ConnectionEndpoint endpoint;
    private final boolean zh, local, s3;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("connection-files").factory());
    private final AtomicBoolean closed = new AtomicBoolean();
    private final CardLayout cards = new CardLayout();
    private final JPanel pages = new JPanel(cards);
    private final JTextField user = new JTextField(24), region = new JTextField("us-east-1"), key = new JTextField();
    private final JPasswordField secret = new JPasswordField(), token = new JPasswordField();
    private final JTextField path = new JTextField();
    private final JLabel status = new JLabel(" ");
    private final JProgressBar progress = new JProgressBar();
    private final JButton connect, stop, up, refresh, upload, download, view;
    private final JTable table = new JTable();
    private final JTextArea preview = new JTextArea();
    private final JLabel previewName = new JLabel();
    private FileSession.Directory directory;
    private FileSession session; // Worker thread only.
    private Future<?> task;
    private volatile int generation;
    private JDialog question;

    public FilesView(ConnectionEndpoint endpoint, Locale locale) {
        super(new BorderLayout(8, 12));
        this.endpoint = endpoint;
        zh = locale != null && "zh".equals(locale.getLanguage());
        local = endpoint.kind().equals("file");
        s3 = endpoint.kind().equals("s3");
        setBorder(BorderFactory.createEmptyBorder(16, 16, 12, 16));
        connect = button(text("连接", "Connect"), this::connect);
        stop = button("", this::disconnect);
        up = button(text("上一级", "Up"), () -> list(directory.parent()));
        refresh = button(text("刷新", "Refresh"), () -> list(directory == null ? endpoint.target() : directory.path()));
        upload = button(local ? text("复制到此处", "Copy here") : text("上传", "Upload"), this::upload);
        download = button(local ? text("另存为", "Save as") : text("下载", "Download"), this::download);
        view = button(text("查看", "View"), this::open);
        if (!local) pages.add(login(), "login");
        pages.add(browser(), "files");
        if (local) pages.add(reader(), "preview");
        add(pages);
        var footer = new JPanel(new BorderLayout(8, 0));
        progress.setPreferredSize(new Dimension(72, 6));
        var actions = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        actions.add(progress);
        actions.add(stop);
        footer.add(status);
        footer.add(actions, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
        updateControls();
        if (local) connect();
    }

    private String text(String chinese, String english) {
        return zh ? chinese : english;
    }

    private static JButton button(String title, Runnable action) {
        var button = new JButton(title);
        button.addActionListener(event -> action.run());
        return button;
    }

    private JComponent login() {
        var center = new JPanel(new GridBagLayout());
        var panel = new JPanel(new GridBagLayout());
        var c = new GridBagConstraints();
        c.anchor = GridBagConstraints.LINE_START;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridwidth = 2;
        c.insets = new Insets(0, 0, 16, 0);
        var title = new JLabel(endpoint.kind().toUpperCase(Locale.ROOT) + "   " + endpoint.target()
                + (endpoint.port() > 0 ? "  ·  " + endpoint.port() : ""));
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 3));
        title.setPreferredSize(new Dimension(360, 28));
        panel.add(title, c);
        user.setText(endpoint.username());
        if (s3) row(panel, text("区域", "Region"), region);
        row(panel, s3 ? "Access key ID" : text("用户名", "Username"), user);
        if (endpoint.kind().equals("sftp")) {
            var line = new JPanel(new BorderLayout(8, 0));
            key.putClientProperty("JTextField.placeholderText", text("可选，使用密码时留空", "Optional for password login"));
            line.add(key);
            line.add(button(text("选择", "Browse"), () -> {
                var picker = new JFileChooser();
                if (picker.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) key.setText(picker.getSelectedFile().getPath());
            }), BorderLayout.EAST);
            row(panel, text("私钥", "Private key"), line);
        }
        row(panel, s3 ? "Secret access key" : endpoint.kind().equals("ftp") ? text("密码", "Password")
                : text("密码或密钥口令", "Password or passphrase"), secret);
        if (s3) {
            token.putClientProperty("JTextField.placeholderText", text("可选，临时凭据需要此项", "For temporary credentials"));
            row(panel, "Session token", token);
        }
        secret.addActionListener(event -> connect.doClick());
        token.addActionListener(event -> connect.doClick());
        c.gridy = panel.getComponentCount();
        c.insets = new Insets(4, 0, 16, 0);
        var hint = new JLabel(endpoint.kind().equals("ftp")
                ? text("FTP 明文传输密码及文件，请仅在可信网络使用。", "FTP sends passwords and files in clear text. Use a trusted network.")
                : text("登录信息仅在本次连接中使用。", "Credentials are used for this connection only."));
        panel.add(hint, c);
        c.gridy++;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.LINE_END;
        panel.add(connect, c);
        center.add(panel);
        return scroll(center);
    }

    private static void row(JPanel panel, String caption, JComponent input) {
        var c = new GridBagConstraints();
        c.gridy = panel.getComponentCount();
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(0, 0, 12, 12);
        var label = new JLabel(caption);
        label.setLabelFor(input);
        panel.add(label, c);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 12, 0);
        panel.add(input, c);
    }

    private static JScrollPane scroll(JComponent content) {
        var scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        return scroll;
    }

    private JPanel browser() {
        var panel = new JPanel(new BorderLayout(8, 12));
        var header = new JPanel(new BorderLayout(8, 8));
        path.setText(local || s3 ? endpoint.target() : "");
        path.getAccessibleContext().setAccessibleName(text("路径", "Path"));
        path.addActionListener(event -> list(path.getText()));
        header.add(up, BorderLayout.WEST);
        header.add(path);
        header.add(refresh, BorderLayout.EAST);
        var bar = new JPanel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        if (local) bar.add(view);
        bar.add(download);
        bar.add(upload);
        header.add(bar, BorderLayout.SOUTH);
        panel.add(header, BorderLayout.NORTH);
        table.setModel(new AbstractTableModel() {
            private final String[] titles = {text("名称", "Name"), text("大小", "Size"), text("修改时间", "Modified")};
            @Override public int getRowCount() { return directory == null ? 0 : directory.entries().size(); }
            @Override public int getColumnCount() { return titles.length; }
            @Override public String getColumnName(int column) { return titles[column]; }
            @Override public Object getValueAt(int row, int column) {
                var entry = directory.entries().get(row);
                return switch (column) {
                    case 0 -> entry.name();
                    case 1 -> entry.directory() ? "" : size(entry.size());
                    default -> entry.modified() == null ? "" : DATE.format(entry.modified());
                };
            }
        });
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            { putClientProperty("html.disable", true); }
            @Override public Component getTableCellRendererComponent(JTable source, Object value, boolean selected,
                                                                      boolean focus, int row, int column) {
                super.getTableCellRendererComponent(source, value, selected, focus, row, column);
                int index = source.convertColumnIndexToModel(column);
                setHorizontalAlignment(index == 1 ? RIGHT : LEFT);
                setIcon(index != 0 ? null : UIManager.getIcon(directory.entries().get(row).directory()
                        ? "FileView.directoryIcon" : "FileView.fileIcon"));
                return this;
            }
        });
        table.setShowGrid(false);
        table.setRowHeight(Math.max(table.getRowHeight(), 30));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(340);
        table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(2).setPreferredWidth(160);
        table.getSelectionModel().addListSelectionListener(event -> updateControls());
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 2 && table.rowAtPoint(event.getPoint()) >= 0) open();
            }
        });
        table.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "files.open");
        table.getActionMap().put("files.open", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { open(); }
        });
        panel.add(scroll(table));
        return panel;
    }

    private JPanel reader() {
        var panel = new JPanel(new BorderLayout(8, 12));
        var bar = new JPanel(new BorderLayout(8, 0));
        bar.add(button(text("返回", "Back"), () -> {
            preview.setText("");
            cards.show(pages, "files");
            count();
        }), BorderLayout.WEST);
        previewName.putClientProperty("html.disable", true);
        bar.add(previewName);
        panel.add(bar, BorderLayout.NORTH);
        preview.setEditable(false);
        preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, preview.getFont().getSize()));
        panel.add(scroll(preview));
        return panel;
    }

    private static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        int unit = Math.min(4, (63 - Long.numberOfLeadingZeros(bytes)) / 10);
        return String.format(Locale.ROOT, "%.1f %ciB", (double) bytes / (1L << (unit * 10)), " KMGT".charAt(unit));
    }

    private FileSession.Entry selected() {
        int row = table.getSelectedRow();
        return directory != null && row >= 0 && row < directory.entries().size() ? directory.entries().get(row) : null;
    }

    private void updateControls() {
        boolean idle = task == null && !closed.get();
        boolean file = selected() != null && !selected().directory();
        connect.setEnabled(idle);
        up.setEnabled(idle && directory != null && directory.parent() != null);
        refresh.setEnabled(idle);
        path.setEnabled(idle);
        table.setEnabled(idle);
        view.setEnabled(idle && file);
        download.setEnabled(idle && file);
        upload.setEnabled(idle && directory != null && !(s3 && directory.path().equals(S3Files.ROOT)));
        stop.setVisible(!idle || (!local && directory != null));
        stop.setText(idle ? text("断开", "Disconnect") : text("取消", "Cancel"));
        progress.setVisible(!idle);
        progress.setIndeterminate(!idle);
    }

    private void connect() {
        if (task != null || closed.get()) return;
        String login = user.getText().strip();
        String identity = key.getText().strip();
        String area = region.getText().strip();
        if (!local && (login.isEmpty() || login.chars().anyMatch(Character::isISOControl))) {
            status.setText(text("请填写有效的登录信息。", "Enter a valid login."));
            return;
        }
        char[] password = secret.getPassword();
        char[] temporary = token.getPassword();
        clearSecrets();
        int request = generation;
        run(text("正在连接…", "Connecting…"), () -> {
            try {
                switch (endpoint.kind()) {
                    case "file" -> session = new LocalFiles();
                    case "ftp" -> {
                        var ftp = new FtpFiles();
                        session = ftp;
                        ftp.connect(endpoint, login, password);
                    }
                    case "sftp" -> {
                        var ssh = new SftpFiles();
                        session = ssh;
                        ssh.connect(endpoint, login, password, identity, fingerprint ->
                                ask(request, text("核对 SSH 主机指纹", "Verify SSH host key"),
                                        endpoint.target() + "  ·  " + endpoint.port() + "\n" + fingerprint + "\n\n"
                                                + text("请与管理员核对以上指纹。仅信任本次连接？",
                                                "Verify the fingerprint with your administrator. Trust for this connection?"),
                                        text("信任一次", "Trust once")));
                    }
                    case "s3" -> session = S3Files.connect(area, login, password, temporary);
                    default -> throw new IllegalArgumentException();
                }
                return session.list(local || s3 ? endpoint.target() : null);
            } catch (Exception | LinkageError error) {
                release();
                throw error;
            } finally {
                Arrays.fill(password, '\0');
                Arrays.fill(temporary, '\0');
            }
        }, this::showDirectory);
    }

    private void list(String target) {
        if (directory == null) {
            if (local) connect();
            return;
        }
        run(text("正在读取…", "Loading…"), () -> session.list(target), this::showDirectory);
    }

    private void showDirectory(FileSession.Directory result) {
        directory = result;
        path.setText(directory.path());
        ((AbstractTableModel) table.getModel()).fireTableDataChanged();
        if (directory.selected() != null) {
            for (int i = 0; i < directory.entries().size(); i++) {
                if (directory.entries().get(i).name().equals(directory.selected())) {
                    table.setRowSelectionInterval(i, i);
                    table.scrollRectToVisible(table.getCellRect(i, 0, true));
                    break;
                }
            }
        }
        cards.show(pages, "files");
        count();
    }

    private void count() {
        status.setText(directory.entries().size() + text(" 项", " items"));
    }

    private void open() {
        var item = selected();
        if (item == null || task != null || closed.get()) return;
        String current = directory.path();
        if (item.directory()) {
            run(text("正在读取…", "Loading…"), () -> session.list(session.child(current, item.name())), this::showDirectory);
        } else if (local) {
            run(text("正在读取…", "Loading…"), () -> LocalFiles.preview(session.child(current, item.name())), content -> {
                previewName.setText(item.name());
                preview.setText(content.text());
                preview.setCaretPosition(0);
                status.setText((content.binary() ? "HEX" : "UTF-8") + text(" · 只读", " · Read only")
                        + (content.truncated() ? text(" · 仅显示文件开头", " · Partial preview") : ""));
                cards.show(pages, "preview");
            });
        } else {
            download();
        }
    }

    private void upload() {
        var picker = new JFileChooser();
        if (picker.showOpenDialog(this) != JFileChooser.APPROVE_OPTION || closed.get()) return;
        Path source = picker.getSelectedFile().toPath();
        String current = directory.path();
        int request = generation;
        run(local ? text("正在复制…", "Copying…") : text("正在上传…", "Uploading…"), () -> {
            if (!Files.isRegularFile(source)) throw new IOException();
            String target = session.child(current, source.getFileName().toString());
            if (!ask(request, local ? text("确认复制", "Confirm copy") : text("确认上传", "Confirm upload"),
                    target + "\n\n" + text("同名文件将被覆盖。", "This replaces any file with the same name."),
                    local ? text("复制", "Copy") : text("上传", "Upload"))) return null;
            session.upload(current, source);
            return session.list(current);
        }, result -> {
            if (result == null) count();
            else {
                showDirectory(result);
                status.setText(text("传输完成", "Transfer complete"));
            }
        });
    }

    private void download() {
        var item = selected();
        if (item == null || item.directory()) return;
        String current = directory.path();
        var picker = new JFileChooser();
        if (!item.name().contains(":")) picker.setSelectedFile(new java.io.File(item.name()));
        if (picker.showSaveDialog(this) != JFileChooser.APPROVE_OPTION || closed.get()) return;
        Path target = picker.getSelectedFile().toPath();
        int request = generation;
        run(local ? text("正在复制…", "Copying…") : text("正在下载…", "Downloading…"), () -> {
            boolean replace = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            if (replace && !ask(request, text("覆盖现有文件？", "Replace existing file?"),
                    target.toString(), text("覆盖", "Replace"))) return false;
            session.download(session.child(current, item.name()), target, replace);
            return true;
        }, done -> status.setText(done ? text("传输完成", "Transfer complete") : text("已取消", "Cancelled")));
    }

    /** Called by an I/O thread, including the SSH key verifier. A timeout or closed dialog always declines. */
    private boolean ask(int request, String title, String message, String accept) {
        var answer = new FutureTask<Boolean>(() -> {
            if (request != generation || closed.get()) return false;
            var body = new JTextArea(message, 5, 48);
            body.setEditable(false);
            body.setLineWrap(true);
            body.setWrapStyleWord(true);
            body.setOpaque(false);
            var options = new Object[]{text("取消", "Cancel"), accept};
            var prompt = new JOptionPane(body, JOptionPane.WARNING_MESSAGE, JOptionPane.DEFAULT_OPTION,
                    null, options, options[0]);
            var dialog = prompt.createDialog(this, title);
            question = dialog;
            try {
                dialog.setVisible(true);
                return accept.equals(prompt.getValue()) && request == generation && !closed.get();
            } finally {
                dialog.dispose();
                question = null;
            }
        });
        SwingUtilities.invokeLater(answer);
        try {
            return answer.get(100, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            answer.cancel(false);
            SwingUtilities.invokeLater(() -> { if (generation == request && question != null) question.dispose(); });
            return false;
        }
    }

    private <T> void run(String message, Callable<T> operation, Consumer<T> success) {
        if (closed.get() || task != null) return;
        status.setText(message);
        int request = generation;
        task = worker.submit(() -> {
            try {
                T result = operation.call();
                SwingUtilities.invokeLater(() -> {
                    if (generation != request || closed.get()) return;
                    task = null;
                    success.accept(result);
                    updateControls();
                });
            } catch (Exception | LinkageError error) {
                SwingUtilities.invokeLater(() -> {
                    if (generation != request || closed.get()) return;
                    task = null;
                    if (directory != null) path.setText(directory.path());
                    status.setText(error instanceof java.nio.file.AccessDeniedException
                            ? text("没有文件访问权限。", "File access denied.")
                            : directory == null && !local
                            ? text("连接失败，请检查地址、凭据及访问权限。", "Connection failed. Check the address, credentials and permissions.")
                            : text("操作失败，请检查路径、连接及访问权限。", "Operation failed. Check the path, connection and permissions."));
                    updateControls();
                });
            }
        });
        updateControls();
    }

    private void clearSecrets() {
        secret.setText("");
        token.setText("");
        if (s3) user.setText("");
    }

    private void release() {
        if (session == null) return;
        try { session.close(); }
        catch (Exception ignored) { /* Disconnected. */ }
        finally { session = null; }
    }

    private void disconnect() {
        generation++;
        clearSecrets();
        if (question != null) question.dispose();
        if (task != null) task.cancel(true);
        task = null;
        if (!local || closed.get() || directory == null) {
            worker.execute(this::release);
            directory = null;
            ((AbstractTableModel) table.getModel()).fireTableDataChanged();
            if (!local) cards.show(pages, "login");
        }
        status.setText(text("已断开或取消。", "Disconnected or cancelled."));
        updateControls();
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        SwingUtilities.invokeLater(() -> {
            disconnect();
            worker.shutdown();
            preview.setText("");
            progress.setIndeterminate(false);
        });
    }
}
