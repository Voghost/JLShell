package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.model.ConnectionProfile;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/** A display protocol is independent of the OS icon, personal tags and plugin availability. */
record SidebarProtocol(String key, String label) {
    static String key(ConnectionProfile profile) {
        return switch (profile.connectionType()) {
            case SSH -> "ssh";
            case TELNET -> "telnet";
            case RSH -> "rsh";
            case SERIAL -> "serial";
            case LOCAL_SHELL -> "shell";
            case WSL -> "wsl";
            case EXTENSION -> {
                String kind = profile.options().getOrDefault("kind", "").strip();
                yield kind.isEmpty() ? "extension" : kind.toLowerCase(Locale.ROOT);
            }
        };
    }

    static SidebarProtocol of(String key, Function<String, String> text) {
        return new SidebarProtocol(key, switch (key) {
            case "telnet" -> "Telnet";
            case "rsh" -> "Rsh";
            case "serial" -> text.apply("connection.type.serial");
            case "shell" -> "Shell";
            case "file" -> text.apply("sidebar.protocol.file");
            case "browser" -> text.apply("sidebar.protocol.browser");
            case "mosh" -> "Mosh";
            case "s3" -> "AWS S3";
            case "extension" -> text.apply("sidebar.protocol.unknown");
            default -> key.toUpperCase(Locale.ROOT);
        });
    }

    String describe(ConnectionProfile profile, boolean includeUser) {
        if (profile.connectionType() == ConnectionType.LOCAL_SHELL) return label;
        String host = Objects.toString(profile.host(), "").strip();
        if (profile.connectionType() == ConnectionType.EXTENSION && (key.equals("browser") || host.contains("://"))) {
            // URL user info, query strings and fragments can contain credentials.
            host = host.split("[?#]", 2)[0];
            int start = host.indexOf("://");
            start = start < 0 ? 0 : start + 3;
            int slash = host.indexOf('/', start);
            int at = host.lastIndexOf('@', slash < 0 ? host.length() : slash);
            if (at >= start) host = host.substring(0, start) + host.substring(at + 1);
        } else if (profile.connectionType() == ConnectionType.SERIAL) {
            String baud = profile.options().get("baudRate");
            if (baud != null && !baud.isBlank()) host += " · " + baud;
        } else if (profile.port() > 0 && !host.isBlank() && profile.connectionType() != ConnectionType.WSL) {
            if (host.indexOf(':') >= 0 && !host.startsWith("[")) host = "[" + host + "]";
            host += ":" + profile.port();
        }
        if (includeUser && profile.username() != null && !profile.username().isBlank()) {
            host = profile.username() + (host.isEmpty() ? "" : "@" + host);
        }
        return host.isEmpty() ? label : label + " · " + host;
    }
}
