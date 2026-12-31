package com.jlshell.connectionpack.mosh;

import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;

import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.swing.*;

/** One SSH bootstrap followed by an independent, authenticated UDP terminal. */
public final class MoshView extends JPanel implements AutoCloseable {
    private final ConnectionEndpoint endpoint;
    private final boolean zh;
    private final JTextField user = new JTextField(24);
    private final JTextField key = new JTextField(24);
    private final JPasswordField password = new JPasswordField(24);
    private final JLabel status = new JLabel(" ");
    private final JButton connect = new JButton();
    private final JButton disconnect = new JButton();
    private final JPanel login = new JPanel(new GridBagLayout());
    private final JPanel verification = new JPanel(new BorderLayout(8, 8));
    private final JTextField fingerprint = new JTextField();
    private volatile Attempt attempt;
    private MoshConnector connection;
    private JediTermWidget terminal;
    private boolean disposed;

    public MoshView(ConnectionEndpoint endpoint, Locale locale) {
        super(new BorderLayout(0, 8));
        this.endpoint = endpoint;
        zh = "zh".equals(locale.getLanguage());
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        var toolbar = new JPanel(new BorderLayout(12, 0));
        toolbar.setOpaque(false);
        var title = new JLabel("Mosh  ·  " + endpoint.target() + "  ·  " + endpoint.port());
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        toolbar.add(title, BorderLayout.WEST);
        toolbar.add(status);
        disconnect.setVisible(false);
        disconnect.addActionListener(event -> {
            if (connection != null && connection.isConnected()) connection.close();
            else showLogin(text("请重新登录", "Sign in again"));
        });
        toolbar.add(disconnect, BorderLayout.EAST);
        add(toolbar, BorderLayout.NORTH);

        login.setOpaque(false);
        user.setText(endpoint.username().isBlank() ? System.getProperty("user.name", "") : endpoint.username());
        key.putClientProperty("JTextField.placeholderText", text("可选，填写本机私钥路径", "Optional local private key path"));
        row(0, text("用户名", "Username"), user);
        row(1, text("私钥", "Private key"), key);
        row(2, text("密码或密钥口令", "Password or passphrase"), password);
        password.addActionListener(event -> { if (attempt == null) connect(); });
        connect.addActionListener(event -> {
            if (attempt == null) connect();
            else {
                connect.setEnabled(false);
                attempt.cancel();
            }
        });
        var trust = new JButton(text("指纹匹配，本次信任", "Trust matching key once"));
        trust.addActionListener(event -> {
            if (attempt != null) attempt.trust.complete(true);
            verification.setVisible(false);
        });
        verification.setOpaque(false);
        verification.add(new JLabel(text("请通过可信渠道核对 SSH 主机指纹", "Check the SSH host fingerprint with your administrator")),
                BorderLayout.NORTH);
        fingerprint.setEditable(false);
        verification.add(fingerprint);
        verification.add(trust, BorderLayout.SOUTH);
        row(3, "", verification);
        row(4, "", connect);
        add(login);
        showLogin(text("使用 SSH 登录，然后切换到 UDP", "Sign in with SSH to start a UDP session"));
    }

    private String text(String chinese, String english) { return zh ? chinese : english; }

    private void row(int index, String title, JComponent input) {
        var c = new GridBagConstraints();
        c.gridy = index;
        c.insets = new Insets(6, 8, 6, 8);
        c.anchor = GridBagConstraints.LINE_START;
        if (!title.isEmpty()) {
            var label = new JLabel(title);
            label.setLabelFor(input);
            c.gridx = 0;
            login.add(label, c);
        }
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        login.add(input, c);
    }

    private void showLogin(String message) {
        if (terminal != null) {
            terminal.close();
            remove(terminal);
            terminal = null;
        }
        if (connection != null) connection.close();
        connection = null;
        disconnect.setVisible(false);
        if (login.getParent() == null) add(login);
        login.setVisible(true);
        verification.setVisible(false);
        fingerprint.setText("");
        for (var field : new JTextField[]{user, key, password}) field.setEnabled(true);
        connect.setEnabled(true);
        connect.setText(text("连接", "Connect"));
        status.setText(message);
        revalidate();
        repaint();
    }

    private void connect() {
        if (disposed || attempt != null) return;
        String loginName = user.getText().strip();
        String keyPath = key.getText().strip();
        if (loginName.isBlank() || (keyPath.isBlank() && password.getDocument().getLength() == 0)) {
            status.setText(text("请填写用户名和密码或私钥", "Enter your username and password or private key"));
            return;
        }
        char[] secret = password.getPassword();
        password.setText("");
        for (var field : new JTextField[]{user, key, password}) field.setEnabled(false);
        connect.setText(text("取消", "Cancel"));
        status.setText(text("正在验证 SSH 主机…", "Verifying SSH host…"));
        Attempt pending = new Attempt();
        attempt = pending;
        pending.task = Thread.ofVirtual().name("connection-pack-mosh-login")
                .start(() -> pending.login(loginName, keyPath, secret));
    }

    private final class Attempt {
        private final CompletableFuture<Boolean> trust = new CompletableFuture<>();
        private volatile boolean cancelled;
        private volatile MoshBootstrap ssh;
        private Thread task;

        void cancel() {
            if (cancelled) return;
            cancelled = true;
            trust.complete(false);
            task.interrupt();
            var session = ssh;
            if (session != null) CompletableFuture.runAsync(session::close);
        }

        boolean verify(String value) {
            SwingUtilities.invokeLater(() -> {
                if (attempt != this || cancelled || disposed) return;
                status.setText(text("等待核对指纹", "Waiting for host verification"));
                fingerprint.setText(value);
                fingerprint.setCaretPosition(0);
                verification.setVisible(true);
                login.revalidate();
            });
            try {
                return trust.get(40, TimeUnit.SECONDS) && !cancelled;
            } catch (Exception ignored) {
                return false;
            }
        }

        void login(String loginName, String keyPath, char[] secret) {
            MoshBootstrap.Ticket received = null;
            try (var bootstrap = new MoshBootstrap()) {
                ssh = bootstrap;
                if (!cancelled) received = bootstrap.start(endpoint, loginName, keyPath, secret, this::verify);
            } catch (IOException | RuntimeException | LinkageError ignored) {
                // SSH errors and server output may include sensitive information.
            } finally {
                Arrays.fill(secret, '\0');
                ssh = null;
                var ticket = received;
                SwingUtilities.invokeLater(() -> {
                    try (ticket) {
                        if (attempt != this || disposed) return;
                        attempt = null;
                        if (cancelled) showLogin(text("已取消", "Cancelled"));
                        else if (ticket != null) startTerminal(ticket);
                        else showLogin(text("连接失败。请检查主机指纹、登录信息和远端 mosh-server。",
                                "Check the host key, credentials and remote mosh-server."));
                    }
                });
            }
        }
    }

    private void startTerminal(MoshBootstrap.Ticket ticket) {
        try {
            var widget = new JediTermWidget(80, 24, new DefaultSettingsProvider());
            terminal = widget;
            connection = new MoshConnector(ticket.address(), ticket.key(), state -> SwingUtilities.invokeLater(() -> {
                if (disposed || widget != terminal) return;
                status.setText(switch (state) {
                    case ONLINE -> text("已连接 · UDP", "Connected · UDP");
                    case RETRYING -> text("正在恢复 UDP 连接…", "Restoring UDP connection…");
                    case ENDED -> text("连接已断开", "Disconnected");
                    case FAILED -> text("UDP 连接失败，请检查网络和远端端口", "UDP failed. Check your network and the server port.");
                });
                if (state == MoshConnector.Status.ENDED || state == MoshConnector.Status.FAILED) {
                    disconnect.setText(text("重新登录", "Sign in again"));
                }
            }));
            status.setText(text("正在连接 UDP…", "Connecting over UDP…"));
            disconnect.setText(text("断开", "Disconnect"));
            disconnect.setVisible(true);
            login.setVisible(false);
            remove(login);
            add(widget);
            widget.setTtyConnector(connection);
            widget.start();
            revalidate();
            repaint();
            widget.requestFocusInWindow();
        } catch (IOException | RuntimeException | LinkageError error) {
            showLogin(text("无法打开 Mosh 终端", "Could not open the Mosh terminal"));
        }
    }

    @Override public void close() {
        if (disposed) return;
        disposed = true;
        password.setText("");
        if (attempt != null) attempt.cancel();
        if (connection != null) connection.close();
        if (terminal != null) terminal.close();
    }
}
