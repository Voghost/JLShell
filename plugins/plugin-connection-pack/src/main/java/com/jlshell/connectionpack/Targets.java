package com.jlshell.connectionpack;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;

import java.net.URI;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** Pure syntax checks shared by the editor and the launcher. No DNS or filesystem access. */
final class Targets {
    private static final Pattern DNS_LABEL = Pattern.compile("[A-Za-z0-9_](?:[A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?");
    private static final Pattern USER = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9._+-]{0,127}");
    private static final Pattern BUCKET = Pattern.compile("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");

    private Targets() {}

    static void validate(ConnectionEndpoint endpoint, boolean zh) {
        String target = endpoint.target();
        if (target.length() > 4096 || target.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(zh ? "地址过长或含无效字符。" : "Target is too long or contains invalid characters.");
        }
        if (!endpoint.username().isEmpty() && !USER.matcher(endpoint.username()).matches()
                && !(endpoint.kind().equals("rdp") && endpoint.username().matches("[a-zA-Z0-9_.@\\\\+-]{1,128}"))) {
            throw new IllegalArgumentException(zh ? "用户名格式不正确，请勿填写密码。" : "Enter a username without a password.");
        }
        switch (endpoint.kind()) {
            case "file" -> {
                if (!localPath(target)) {
                    throw new IllegalArgumentException(zh ? "请填写本地文件或目录的绝对路径。" : "Enter an absolute local file or folder path.");
                }
            }
            case "browser" -> {
                if (!webAddress(target)) {
                    throw new IllegalArgumentException(zh ? "请填写不含账号、查询参数和片段的 HTTP(S) 地址。"
                            : "Enter an HTTP(S) URL without credentials, query or fragment.");
                }
            }
            case "s3" -> validateBucket(target, zh);
            case "xdmcp", "rdp", "vnc", "ftp", "sftp", "mosh" -> {
                if (endpoint.port() < 1 || endpoint.port() > 65535 || !host(target)) {
                    throw new IllegalArgumentException(zh ? "请分别填写有效的主机名或 IP 地址与端口号。"
                            : "Enter a hostname or IP address and a separate port number.");
                }
            }
            default -> throw new IllegalArgumentException(zh ? "未知连接类型。" : "Unknown connection type.");
        }
    }

    private static boolean host(String target) {
        if (target.isEmpty() || target.length() > 254) return false;
        if (target.contains(":")) {
            String raw = target.startsWith("[") && target.endsWith("]") ? target.substring(1, target.length() - 1) : target;
            if (!raw.matches("[0-9a-fA-F:.]+")) return false;
            try {
                // URI checks the IPv6 literal without looking up a host on the EDT.
                return URI.create("http://[" + raw + "]/").getHost() != null;
            } catch (IllegalArgumentException ignored) {
                return false;
            }
        }
        String name = target.endsWith(".") ? target.substring(0, target.length() - 1) : target;
        for (String label : name.split("\\.", -1)) {
            if (!DNS_LABEL.matcher(label).matches()) return false;
        }
        return true;
    }

    private static boolean webAddress(String target) {
        try {
            URI uri = URI.create(target);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getPort() != 0 && uri.getPort() <= 65535
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getPath().chars().noneMatch(Character::isISOControl);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean localPath(String target) {
        try {
            Path path = Path.of(target);
            return !target.startsWith("//") && path.isAbsolute() && !path.toString().startsWith("\\\\");
        } catch (InvalidPathException ignored) {
            return false;
        }
    }

    private static void validateBucket(String target, boolean zh) {
        if (target.equals("s3://")) return;
        int slash = target.indexOf('/', 5);
        String bucket = target.startsWith("s3://") ? target.substring(5, slash == -1 ? target.length() : slash) : "";
        if (!BUCKET.matcher(bucket).matches() || bucket.contains("..") || bucket.matches("[0-9]+(\\.[0-9]+){3}")
                || target.contains("?") || target.contains("#") || target.contains("\"")) {
            throw new IllegalArgumentException(zh ? "请填写 s3:// 或 s3://存储桶/前缀，不要附带凭据。"
                    : "Use s3:// or s3://bucket/prefix without credentials.");
        }
    }
}
