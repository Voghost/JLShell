package com.jlshell.connectionpack.xdmcp;

import com.jlshell.connectionpack.DesktopForm;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.awt.*;
import java.util.Locale;
import javax.swing.*;

public final class XdmcpView extends JPanel implements AutoCloseable {
    private final JLabel status = new JLabel();
    private final JButton button = new JButton();
    private final JComboBox<String> size = new JComboBox<>(new String[]{"1024 × 768", "1280 × 800", "1440 × 900", "1920 × 1080"});
    private final JScrollPane viewport = new JScrollPane();
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final boolean zh;
    private final ConnectionEndpoint endpoint;
    private XdmcpSession session;
    private boolean disposed;

    public XdmcpView(ConnectionEndpoint endpoint, Locale locale) {
        super(new BorderLayout(0, 10));
        zh = "zh".equals(locale.getLanguage());
        this.endpoint = endpoint;
        setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        var top = new JPanel(new BorderLayout(12, 0));
        top.add(new JLabel("XDMCP   " + endpoint.target() + "  ·  " + endpoint.port()));
        size.setSelectedIndex(1);
        size.setPreferredSize(new Dimension(280, size.getPreferredSize().height));
        var start = new JButton(t("连接", "Connect"));
        start.setName("xdmcp.connect");
        start.addActionListener(e -> connect());
        var login = new DesktopForm(t("连接 XDMCP 桌面", "Connect to XDMCP"))
                .field(t("显示分辨率", "Display resolution"), size)
                .build(start, null);
        button.setName("xdmcp.disconnect");
        button.setText(t("断开", "Disconnect"));
        button.addActionListener(e -> stop());
        top.add(button, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);
        viewport.setBorder(null);
        content.add(login, "login");
        content.add(viewport, "desktop");
        add(content);
        add(status, BorderLayout.SOUTH);
        stop();
    }

    private String t(String cn, String en) { return zh ? cn : en; }

    private void connect() {
        if (disposed || session != null) return;
        String[] wh = size.getSelectedItem().toString().split(" × ");
        int width = Integer.parseInt(wh[0]), height = Integer.parseInt(wh[1]);
        var surface = new JPanel(null);
        surface.setPreferredSize(new Dimension(width, height));
        viewport.setViewportView(surface);
        var current = new XdmcpSession();
        session = current;
        button.setVisible(true);
        cards.show(content, "desktop");
        status.setText(t("等待显示管理器回连…", "Waiting for display manager…"));
        Thread.ofVirtual().name("xdmcp").start(() -> {
            try (var display = new XDisplay(surface, width, height)) {
                current.run(endpoint, display, number -> SwingUtilities.invokeLater(() -> {
                    if (session == current) status.setText("X11  :" + number + "   ·   " + width + " × " + height);
                }));
            } catch (Exception | LinkageError failure) {
                SwingUtilities.invokeLater(() -> {
                    if (session != current) return;
                    stop();
                    status.setText(t("连接中断，请检查 XDMCP 服务、回连路径和显示授权。", "Disconnected. Check XDMCP, the return route and display authorization."));
                });
            } finally { current.close(); }
        });
    }

    private void stop() {
        if (session != null) session.close();
        session = null;
        button.setVisible(false);
        cards.show(content, "login");
        viewport.setViewportView(null);
        status.setText(t("连接会临时监听 X11 端口，仅允许目标主机携带会话凭证回连。仅在可信网络中使用。",
                "Opens an X11 listener for the selected host and its session cookie. Use a trusted network."));
    }

    @Override public void close() {
        disposed = true;
        stop();
    }
}
