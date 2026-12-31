package com.jlshell.connectionpack.rdp;

import com.jlshell.connectionpack.DesktopForm;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.sun.jna.Pointer;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** An embedded, NLA-only remote desktop. Each attempt owns a fresh native connection. */
public final class RdpView extends JPanel implements AutoCloseable {
    private final ConnectionEndpoint endpoint;
    private final boolean chinese;
    private final JTextField user = new JTextField(24);
    private final JTextField domain = new JTextField(24);
    private final JPasswordField password = new JPasswordField(24);
    private final JLabel status = new JLabel();
    private final JButton start = new JButton();
    private final JButton stop = new JButton();
    private final JButton attention = new JButton("Ctrl + Alt + Del");
    private final JPanel content = new JPanel(new BorderLayout());
    private final JScrollPane form;
    private volatile boolean closed;
    private Session current;

    public RdpView(ConnectionEndpoint endpoint, Locale locale) {
        super(new BorderLayout());
        this.endpoint = endpoint;
        this.chinese = locale != null && "zh".equals(locale.getLanguage());
        int split = endpoint.username().indexOf('\\');
        if (split > 0) domain.setText(endpoint.username().substring(0, split));
        user.setText(endpoint.username().substring(split + 1));
        user.setName("rdp.username");
        domain.setName("rdp.domain");
        password.setName("rdp.password");
        start.setName("rdp.connect");
        stop.setName("rdp.disconnect");
        start.setText(tr("连接", "Connect"));
        start.addActionListener(e -> connect());
        password.addActionListener(e -> connect());
        user.addActionListener(e -> password.requestFocusInWindow());
        stop.addActionListener(e -> cancel());
        attention.setFocusable(false);
        attention.addActionListener(e -> {
            if (current == null) return;
            RdpInput input = current.input;
            input.key(0x1d, true);
            input.key(0x38, true);
            input.key(0xe053, true);
            input.key(0xe053, false);
            input.key(0x38, false);
            input.key(0x1d, false);
            current.canvas.requestFocusInWindow();
        });

        var header = new JPanel(new BorderLayout(12, 0));
        header.setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 8));
        var target = new JLabel("RDP    " + endpoint.target() + "  ·  " + endpoint.port());
        target.setFont(target.getFont().deriveFont(Font.BOLD));
        target.setToolTipText(target.getText());
        var actions = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        actions.add(attention);
        actions.add(stop);
        header.add(target, BorderLayout.CENTER);
        header.add(actions, BorderLayout.EAST);
        var top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.CENTER);
        top.add(new JSeparator(), BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);
        add(content, BorderLayout.CENTER);

        form = new DesktopForm(tr("登录远程桌面", "Sign in to Remote Desktop"))
                .field(tr("用户名", "Username"), user)
                .field(tr("域（可选）", "Domain (optional)"), domain)
                .field(tr("密码", "Password"), password)
                .build(start, status);
        showForm(tr("使用网络级别身份验证 (NLA)", "Network Level Authentication (NLA)"));
    }

    private String tr(String zh, String en) {
        return chinese ? zh : en;
    }

    private void display(JComponent component) {
        content.removeAll();
        content.add(component, BorderLayout.CENTER);
        content.revalidate();
        content.repaint();
    }

    private void showForm(String message) {
        current = null;
        status.setText(message);
        attention.setVisible(false);
        stop.setVisible(false);
        start.setEnabled(true);
        user.setEnabled(true);
        domain.setEnabled(true);
        password.setEnabled(true);
        display(form);
    }

    private void connect() {
        if (closed || current != null) return;
        String name = user.getText().strip();
        String realm = domain.getText().strip();
        int slash = name.indexOf('\\');
        if (slash > 0 && realm.isEmpty()) {
            realm = name.substring(0, slash);
            name = name.substring(slash + 1);
        }
        if (name.isBlank() || name.contains("\\") || password.getDocument().getLength() == 0) {
            status.setText(tr("请输入用户名和密码，并检查域名。", "Check your username, password and domain."));
            return;
        }
        char[] secret = password.getPassword();
        password.setText("");
        start.setEnabled(false);
        user.setEnabled(false);
        domain.setEnabled(false);
        password.setEnabled(false);
        stop.setEnabled(true);
        stop.setText(tr("取消", "Cancel"));
        stop.setVisible(true);
        status.setText(tr("正在连接…", "Connecting…"));
        current = new Session();
        current.begin(name, realm, secret);
    }

    private void cancel() {
        if (current == null) return;
        current.cancelled = true;
        current.approval.complete(false);
        stop.setEnabled(false);
        attention.setVisible(false);
        status.setText(tr("正在断开…", "Disconnecting…"));
        display(form);
    }

    @Override public void close() {
        closed = true;
        Runnable cleanup = () -> {
            cancel();
            current = null;
            password.setText("");
            content.removeAll();
        };
        if (SwingUtilities.isEventDispatchThread()) cleanup.run();
        else SwingUtilities.invokeLater(cleanup);
    }

    private String message(int code) {
        return switch (code) {
            case 0, 7 -> tr("已断开", "Disconnected");
            case 1 -> tr("请检查地址、账号和密码。", "Check the address and credentials.");
            case 2 -> tr("无法连接或网络中断。", "The network connection failed or was lost.");
            case 3 -> tr("RDP 协商失败，服务器需支持 NLA。", "RDP negotiation failed. NLA is required.");
            case 4 -> tr("TLS 验证失败，请检查证书、主机名和有效期。", "TLS failed. Check the certificate, hostname and dates.");
            case 5 -> tr("登录失败，请检查域、账号和密码。", "Sign-in failed. Check the domain and credentials.");
            case 6 -> tr("服务器的远程桌面配置不受支持。", "Unsupported remote desktop configuration.");
            default -> tr("无法加载此平台的 RDP 组件。", "Cannot load the RDP component for this platform.");
        };
    }

    private final class Session {
        private final RdpInput input = new RdpInput();
        private final RdpCanvas canvas = new RdpCanvas(input);
        private final CompletableFuture<Boolean> approval = new CompletableFuture<>();
        private volatile boolean cancelled;
        private int phase;

        void begin(String name, String realm, char[] secret) {
            Thread.ofPlatform().daemon(true).name("jlshell-rdp").stackSize(8L << 20).start(() -> {
                int outcome = -1;
                try {
                    outcome = RdpNative.run(endpoint.target(), endpoint.port(), name, realm, secret,
                            this::poll, this::draw, this::verify);
                } catch (IOException | RuntimeException | LinkageError ignored) {
                    // Do not expose native diagnostics or credentials in the UI or logs.
                } finally {
                    Arrays.fill(secret, '\0');
                    int code = outcome;
                    SwingUtilities.invokeLater(() -> {
                        if (!closed && current == this) showForm(message(cancelled ? 7 : code));
                    });
                }
            });
        }

        private void update(Runnable action) {
            SwingUtilities.invokeLater(() -> {
                if (!closed && !cancelled && current == this) action.run();
            });
        }

        private long poll(int stage) {
            if (closed || cancelled) return -1;
            if (stage > phase) {
                phase = stage;
                update(() -> {
                    if (stage == 3) {
                        stop.setText(tr("断开", "Disconnect"));
                        attention.setVisible(true);
                        display(canvas);
                        canvas.requestFocusInWindow();
                    } else {
                        status.setText(stage == 1 ? tr("正在验证证书…", "Checking certificate…")
                                : tr("正在登录…", "Signing in…"));
                        display(form);
                    }
                });
            }
            return stage == 3 ? input.poll() : 0;
        }

        private int draw(Pointer pixels, int w, int h, int l, int t, int r, int b) {
            return closed || cancelled ? 1 : canvas.draw(pixels, w, h, l, t, r, b);
        }

        private int verify(Pointer der, int length) {
            if (closed || cancelled || approval.isDone()) return 0;
            try {
                String fingerprint = RdpCertificate.fingerprint(der, length);
                update(() -> showFingerprint(fingerprint));
                return approval.get(90, TimeUnit.SECONDS) && !closed && !cancelled ? 1 : 0;
            } catch (GeneralSecurityException | ExecutionException | TimeoutException e) {
                return 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return 0;
            } finally {
                approval.complete(false);
            }
        }

        private void showFingerprint(String fingerprint) {
            if (approval.isDone()) return;
            var panel = new JPanel(new BorderLayout(8, 16));
            var title = new JLabel(tr("核对自签名证书", "Verify the self-signed certificate"));
            title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 3));
            panel.add(title, BorderLayout.NORTH);
            var text = new JTextArea(tr("请通过可信渠道向管理员核对 SHA-256 指纹。", "Confirm this SHA-256 fingerprint with your administrator.")
                    + "\n" + tr("只有完全一致时才可继续登录。", "Continue only if it matches exactly.")
                    + "\n\n" + fingerprint.substring(0, 47) + "\n" + fingerprint.substring(48));
            text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, title.getFont().getSize()));
            text.setEditable(false);
            text.setOpaque(false);
            panel.add(text, BorderLayout.CENTER);
            var actions = new JPanel(new FlowLayout(FlowLayout.TRAILING));
            var reject = new JButton(tr("拒绝", "Reject"));
            var accept = new JButton(tr("已核对，仅信任本次", "Verified, trust once"));
            reject.addActionListener(e -> cancel());
            accept.addActionListener(e -> {
                accept.setEnabled(false);
                approval.complete(true);
            });
            actions.add(reject);
            actions.add(accept);
            panel.add(actions, BorderLayout.SOUTH);
            panel.registerKeyboardAction(e -> cancel(), KeyStroke.getKeyStroke("ESCAPE"),
                    WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
            display(DesktopForm.centered(panel));
            reject.requestFocusInWindow();
        }
    }
}
