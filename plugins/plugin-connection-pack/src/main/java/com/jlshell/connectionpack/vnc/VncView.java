package com.jlshell.connectionpack.vnc;

import com.jlshell.connectionpack.DesktopForm;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;

/** An RFB framebuffer is displayed at native size or fitted to the current Swing split. */
public final class VncView extends JPanel implements AutoCloseable {
    private final boolean zh;
    private final ConnectionEndpoint endpoint;
    private final JLabel status = new JLabel();
    private final JPasswordField password = new JPasswordField(24);
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING, 10, 4));
    private final JCheckBox allowNone, fit;
    private final JButton toggle;
    private final Screen screen = new Screen();
    private final JScrollPane scroll = new JScrollPane(screen);
    private final Map<Integer, Integer> pressed = new HashMap<>();
    private RfbClient client;
    private String remoteText;
    private boolean disposed;

    public VncView(ConnectionEndpoint endpoint, Locale locale) {
        super(new BorderLayout(0, 8));
        this.endpoint = endpoint;
        zh = "zh".equals(locale.getLanguage());
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        allowNone = new JCheckBox(t("允许无认证连接", "Allow unauthenticated session"));
        fit = new JCheckBox(t("适应窗口", "Fit to view"), true);
        fit.addActionListener(e -> screen.layoutImage());
        toggle = new JButton(t("断开", "Disconnect"));
        toggle.setName("vnc.disconnect");
        toggle.addActionListener(e -> disconnect(t("已断开", "Disconnected")));
        toggle.setVisible(false);
        var start = new JButton(t("连接", "Connect"));
        start.setName("vnc.connect");
        start.addActionListener(e -> connect());
        password.setName("vnc.password");
        password.addActionListener(e -> connect());
        var login = new DesktopForm(t("登录 VNC 桌面", "Sign in to VNC"))
                .field(t("VNC 密码", "VNC password"), password)
                .row(allowNone, 16).build(start, null);
        content.add(login, "login");
        content.add(scroll, "desktop");
        controls.add(fit);
        controls.add(button("Ctrl + Alt + Del", () -> {
            int[] keys = {0xffe3, 0xffe9, 0xffff};
            for (int key : keys) client.key(true, key);
            for (int i = keys.length - 1; i >= 0; i--) client.key(false, keys[i]);
        }));
        controls.add(button(t("发送剪贴板", "Send clipboard"), this::sendClipboard));
        controls.add(button(t("接收剪贴板", "Receive clipboard"), this::receiveClipboard));
        controls.setVisible(false);
        var bar = new JPanel(new BorderLayout(12, 0));
        bar.add(new JLabel("VNC   " + endpoint.target() + "  ·  " + endpoint.port()), BorderLayout.WEST);
        bar.add(controls);
        bar.add(toggle, BorderLayout.EAST);
        add(bar, BorderLayout.NORTH);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(new Color(0x181b20));
        scroll.setWheelScrollingEnabled(false);
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { screen.layoutImage(); }
        });
        add(content);
        status.setText(t("经典 VNC 使用密码的前 8 个字节。画面和输入未加密，请仅在可信网络中使用。",
                "Classic VNC uses the first 8 password bytes. Use a trusted network. Video and input are unencrypted."));
        add(status, BorderLayout.SOUTH);
    }

    private String t(String cn, String en) { return zh ? cn : en; }

    private JButton button(String text, Runnable action) {
        var b = new JButton(text);
        b.addActionListener(e -> {
            if (client == null) return;
            action.run();
            screen.requestFocusInWindow();
        });
        return b;
    }

    private void sendClipboard() {
        try {
            var value = (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            if (value.length() > 1_048_576 || value.chars().anyMatch(c -> c > 255)) {
                status.setText(t("经典 VNC 仅支持 1 MiB 以内的 Latin-1 剪贴板文本。", "Only Latin-1 text up to 1 MiB is supported."));
            } else client.paste(value);
        } catch (Exception failure) {
            status.setText(t("无法读取剪贴板文本", "Could not read clipboard text"));
        }
    }

    private void receiveClipboard() {
        if (remoteText == null) {
            status.setText(t("远端尚未发送文本", "No text received yet"));
            return;
        }
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(remoteText), null);
        } catch (IllegalStateException | SecurityException failure) {
            status.setText(t("无法写入剪贴板", "Could not update the clipboard"));
        }
    }

    private void connect() {
        if (disposed || client != null) return;
        var session = new RfbClient();
        client = session;
        char[] secret = password.getPassword();
        password.setText("");
        boolean allow = allowNone.isSelected();
        cards.show(content, "desktop");
        toggle.setVisible(true);
        status.setText(t("正在连接…", "Connecting…"));
        var pending = new AtomicBoolean();
        Thread.ofVirtual().name("vnc-session").start(() -> {
            String message = t("连接已关闭", "Connection closed");
            try {
                session.run(endpoint.target(), endpoint.port(), secret, allow, image -> {
                    if (!pending.compareAndSet(false, true) && screen.image == image) return;
                    SwingUtilities.invokeLater(() -> {
                        pending.set(false);
                        if (client != session) return;
                        if (screen.image != image) {
                            screen.image = image;
                            screen.layoutImage();
                            controls.setVisible(true);
                            screen.requestFocusInWindow();
                            status.setText(image.getWidth() + " × " + image.getHeight() + t("   ·   未加密", "   ·   Unencrypted"));
                        }
                        screen.repaint();
                    });
                }, text -> SwingUtilities.invokeLater(() -> { if (client == session) remoteText = text; }));
            } catch (RfbClient.Failure failure) {
                message = switch (failure.problem) {
                    case AUTH -> t("认证失败，请检查 VNC 密码。", "Authentication failed. Check your VNC password.");
                    case PASSWORD -> t("请提供有效的 VNC 密码。", "Provide a valid VNC password.");
                    case NO_AUTH -> t("此服务未要求密码。仅在可信网络中勾选允许无认证连接。", "This server requires no password. Allow only on trusted networks.");
                    case UNSUPPORTED -> t("服务未提供支持的标准 VNC 认证方式。", "The server did not offer a supported VNC security type.");
                    case INVALID -> t("收到无效的 RFB 数据。", "Invalid RFB data.");
                };
            } catch (IOException | RuntimeException error) {
                message = t("连接中断，请检查主机、端口及服务状态。", "Connection lost. Check the server and port.");
            } finally {
                Arrays.fill(secret, '\0');
                session.close();
                String reason = message;
                SwingUtilities.invokeLater(() -> { if (client == session) disconnect(reason); });
            }
        });
    }

    private void disconnect(String reason) {
        if (client != null) client.close();
        client = null;
        remoteText = null;
        pressed.clear();
        screen.image = null;
        screen.mask = 0;
        screen.layoutImage();
        status.setText(reason);
        toggle.setVisible(false);
        controls.setVisible(false);
        cards.show(content, "login");
        allowNone.setSelected(false);
    }

    @Override public void close() {
        disposed = true;
        password.setText("");
        disconnect("");
    }

    private final class Screen extends JComponent {
        private volatile BufferedImage image;
        private int mask;
        Screen() {
            setFocusable(true);
            setFocusTraversalKeysEnabled(false);
            var mouse = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) { requestFocusInWindow(); pointer(e); }
                @Override public void mouseMoved(MouseEvent e) { pointer(e); }
                @Override public void mouseDragged(MouseEvent e) { pointer(e); }
                @Override public void mouseReleased(MouseEvent e) { pointer(e); }
                @Override public void mouseWheelMoved(MouseWheelEvent e) { pointer(e); }
            };
            addMouseListener(mouse);
            addMouseWheelListener(mouse);
            addMouseMotionListener(mouse);
            addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if (client == null) return;
                    int key = keysym(e);
                    if (key != 0) {
                        pressed.put(e.getKeyCode(), key);
                        client.key(true, key);
                    }
                    e.consume();
                }
                @Override public void keyReleased(KeyEvent e) {
                    Integer key = pressed.remove(e.getKeyCode());
                    if (key != null && client != null) client.key(false, key);
                    e.consume();
                }
            });
            addFocusListener(new FocusAdapter() {
                @Override public void focusLost(FocusEvent e) {
                    if (client != null) {
                        pressed.values().forEach(key -> client.key(false, key));
                        if (mask != 0) client.pointer(0, 0, 0);
                    }
                    mask = 0;
                    pressed.clear();
                }
            });
        }

        private void pointer(MouseEvent event) {
            if (client == null || image == null) return;
            Rectangle r = area();
            int x = Math.clamp((event.getX() - r.x) * image.getWidth() / r.width, 0, image.getWidth() - 1);
            int y = Math.clamp((event.getY() - r.y) * image.getHeight() / r.height, 0, image.getHeight() - 1);
            mask = (event.getModifiersEx() >>> 10) & 7;
            if (event instanceof MouseWheelEvent wheel) client.pointer(mask | (wheel.getWheelRotation() < 0 ? 8 : 16), x, y);
            client.pointer(mask, x, y);
        }

        void layoutImage() {
            var size = scroll.getViewport().getExtentSize();
            if (image != null && !fit.isSelected()) size = new Dimension(image.getWidth(), image.getHeight());
            setPreferredSize(size);
            revalidate();
            repaint();
        }

        private Rectangle area() {
            int w = image.getWidth(), h = image.getHeight();
            double scale = fit.isSelected() ? Math.min((double)getWidth()/w, (double)getHeight()/h) : 1;
            int sw = Math.max(1, (int)(w * scale)), sh = Math.max(1, (int)(h * scale));
            return new Rectangle((getWidth()-sw)/2, (getHeight()-sh)/2, sw, sh);
        }

        @Override protected void paintComponent(Graphics g) {
            if (image == null) return;
            Rectangle r = area();
            ((Graphics2D)g).setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, r.x, r.y, r.width, r.height, null);
        }
    }

    static int keysym(KeyEvent event) {
        int key = event.getKeyCode();
        if (key >= KeyEvent.VK_F1 && key <= KeyEvent.VK_F12) return 0xffbe + key - KeyEvent.VK_F1;
        if (key >= KeyEvent.VK_A && key <= KeyEvent.VK_Z && event.isControlDown()) return key + 32;
        return switch (key) {
            case KeyEvent.VK_BACK_SPACE -> 0xff08;
            case KeyEvent.VK_TAB -> 0xff09;
            case KeyEvent.VK_ENTER -> 0xff0d;
            case KeyEvent.VK_ESCAPE -> 0xff1b;
            case KeyEvent.VK_HOME -> 0xff50;
            case KeyEvent.VK_LEFT -> 0xff51;
            case KeyEvent.VK_UP -> 0xff52;
            case KeyEvent.VK_RIGHT -> 0xff53;
            case KeyEvent.VK_DOWN -> 0xff54;
            case KeyEvent.VK_PAGE_UP -> 0xff55;
            case KeyEvent.VK_PAGE_DOWN -> 0xff56;
            case KeyEvent.VK_END -> 0xff57;
            case KeyEvent.VK_INSERT -> 0xff63;
            case KeyEvent.VK_DELETE -> 0xffff;
            case KeyEvent.VK_SHIFT -> 0xffe1;
            case KeyEvent.VK_CONTROL -> 0xffe3;
            case KeyEvent.VK_ALT -> 0xffe9;
            case KeyEvent.VK_META, KeyEvent.VK_WINDOWS -> 0xffeb;
            default -> {
                char c = event.getKeyChar();
                yield c == KeyEvent.CHAR_UNDEFINED || c < 32 ? 0 : c < 256 ? c : 0x01000000 | c;
            }
        };
    }
}
