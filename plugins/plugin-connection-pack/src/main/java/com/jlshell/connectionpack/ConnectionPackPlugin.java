package com.jlshell.connectionpack;

import com.jlshell.connectionpack.browser.BrowserView;
import com.jlshell.connectionpack.files.FilesView;
import com.jlshell.connectionpack.mosh.MoshView;
import com.jlshell.connectionpack.rdp.RdpView;
import com.jlshell.connectionpack.vnc.VncView;
import com.jlshell.connectionpack.xdmcp.XdmcpView;
import com.jlshell.plugin.api.JlShellProgramPlugin;
import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.jlshell.plugin.api.connection.ConnectionKind;
import java.awt.BorderLayout;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;

/** Each open creates an independent, disposable client inside the host workspace. */
public final class ConnectionPackPlugin implements JlShellProgramPlugin {
    private final Set<Page> pages = ConcurrentHashMap.newKeySet();
    private volatile boolean active;

    @Override public String id() { return "com.jlshell.connection-pack"; }
    @Override public String version() { return "1.1.0"; }
    @Override public String minHostVersionInclusive() { return "0.3.11"; }
    @Override public String author() { return "JLShell"; }
    @Override public String displayName() { return "连接扩展包"; }
    @Override public String displayName(Locale locale) { return chinese(locale) ? displayName() : "Connection Pack"; }
    @Override public String description() {
        return "在 JLShell 内使用远程桌面、文件传输、网页浏览、Mosh 和 AWS S3，无需另装客户端。";
    }
    @Override public String description(Locale locale) {
        return chinese(locale) ? description()
                : "Remote desktops, file transfers, browsing, Mosh and AWS S3 in JLShell without external clients.";
    }

    @Override public void activate(ProgramPluginContext context) { active = true; }

    @Override public void deactivate() {
        active = false;
        for (var page : List.copyOf(pages)) {
            if (SwingUtilities.isEventDispatchThread()) page.close();
            else SwingUtilities.invokeLater(page::close);
        }
    }

    private static boolean chinese(Locale locale) { return locale != null && "zh".equals(locale.getLanguage()); }

    @Override public List<ConnectionKind> connectionKinds(Locale locale) {
        boolean zh = chinese(locale);
        String host = zh ? "主机" : "Host";
        String example = zh ? "主机名或 IP 地址" : "Hostname or IP address";
        return List.of(
                new ConnectionKind("xdmcp", "XDMCP", host, example, 177, false,
                        zh ? "在内置 X11 显示器中登录。远端需支持 XDMCP 并能回连本机。数据未加密，仅限可信网络。"
                                : "Embedded X11 display. Requires XDMCP and a return route to this machine. Trusted networks only."),
                new ConnectionKind("rdp", "RDP", host, example, 3389, true,
                        zh ? "在远程桌面标签页中确认服务器身份并登录。"
                                : "Verify the server and sign in inside the remote desktop tab."),
                new ConnectionKind("vnc", "VNC", host, example, 5900, false,
                        zh ? "请填写完整的 TCP 端口。支持标准 VNC 密码认证。画面未加密，请使用可信网络或安全隧道。"
                                : "Use a full TCP port. Supports classic VNC password authentication. Use a trusted network or secure tunnel."),
                new ConnectionKind("ftp", "FTP", host, example, 21, true,
                        zh ? "在文件标签页中登录并传输文件。FTP 使用明文传输，建议优先使用 SFTP。"
                                : "Sign in to transfer files. FTP sends credentials in clear text. Prefer SFTP."),
                new ConnectionKind("sftp", "SFTP", host, example, 22, true,
                        zh ? "连接时核对 SSH 主机指纹，在文件标签页中登录和传输文件。"
                                : "Verify the SSH host key and sign in to transfer files."),
                new ConnectionKind("file", zh ? "文件" : "Files", zh ? "本地路径" : "Local path",
                        File.separatorChar == '\\' ? "C:\\Users\\Public" : "/tmp", 0, false,
                        zh ? "在标签页内浏览本地目录。输入文件或目录的绝对路径。"
                                : "Enter an absolute file or directory path to browse it inside JLShell."),
                new ConnectionKind("browser", zh ? "浏览器" : "Browser", zh ? "网址" : "URL", "https://example.com/", 0, false,
                        zh ? "浏览静态 HTTP(S) 网页，不支持 JavaScript 或表单。保存的地址不能含账号、查询参数或片段。"
                                : "Static HTTP(S) pages only. No JavaScript or forms. Omit credentials, query and fragment from saved URLs."),
                new ConnectionKind("mosh", "Mosh", host, example, 22, true,
                        zh ? "使用内置 SSH 客户端登录。远端需要 mosh-server 和可用的 UDP 通道。"
                                : "Embedded SSH login. The remote host needs mosh-server and UDP connectivity."),
                new ConnectionKind("s3", "AWS S3", zh ? "存储桶路径" : "S3 URI", "s3://my-bucket/prefix/", 0, false,
                        zh ? "输入 s3:// 查看存储桶，或指定桶名和前缀。登录信息仅在当前标签页中使用。"
                                : "Use s3:// for buckets or specify a bucket and prefix. Credentials stay in this tab."));
    }

    @Override public void validateConnection(ConnectionEndpoint endpoint, Locale locale) {
        Targets.validate(endpoint, chinese(locale));
    }

    @Override public JComponent connectionView(ConnectionEndpoint endpoint, Locale locale) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Swing EDT required");
        if (!active) throw disabled(locale);
        validateConnection(endpoint, locale);
        String host = endpoint.target();
        if (host.startsWith("[") && host.endsWith("]") && host.contains(":")) {
            endpoint = new ConnectionEndpoint(endpoint.kind(), host.substring(1, host.length() - 1),
                    endpoint.port(), endpoint.username());
        }
        Page page = switch (endpoint.kind()) {
            case "xdmcp" -> new Page(new XdmcpView(endpoint, locale));
            case "rdp" -> new Page(new RdpView(endpoint, locale));
            case "vnc" -> new Page(new VncView(endpoint, locale));
            case "sftp", "ftp", "file", "s3" -> new Page(new FilesView(endpoint, locale));
            case "browser" -> new Page(new BrowserView(endpoint, locale));
            case "mosh" -> new Page(new MoshView(endpoint, locale));
            default -> throw new IllegalArgumentException();
        };
        pages.add(page);
        if (!active) {
            page.close();
            throw disabled(locale);
        }
        return page;
    }

    private IllegalStateException disabled(Locale locale) {
        return new IllegalStateException(chinese(locale) ? "请启用连接扩展包。" : "Enable Connection Pack first.");
    }

    private final class Page extends JPanel implements AutoCloseable {
        private final AtomicBoolean disposed = new AtomicBoolean();
        private final AutoCloseable client;

        private <T extends JComponent & AutoCloseable> Page(T view) {
            super(new BorderLayout());
            setName("connection-pack." + view.getClass().getSimpleName());
            client = view;
            add(view);
        }

        @Override public void close() {
            if (!disposed.compareAndSet(false, true)) return;
            pages.remove(this);
            try {
                client.close();
            } catch (Exception | LinkageError failure) {
                System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                        "Connection cleanup failed ({0})", failure.getClass().getSimpleName());
            } finally {
                removeAll();
            }
        }
    }
}
