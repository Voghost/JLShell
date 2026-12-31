package com.jlshell.ui.view;

import java.net.IDN;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.regex.Pattern;

/** Extracts a host for the SSH form without resolving a name or changing the SSH port. */
final class ConnectionHostInput {
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*://");
    private static final Pattern DOTTED_NUMBER = Pattern.compile("[0-9.]+");
    private static final Pattern IPV4 = Pattern.compile("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}");
    private static final Pattern ZONE = Pattern.compile("[a-zA-Z0-9_.~-]+");
    private static final Pattern PORT = Pattern.compile(":[0-9]{1,5}");
    private static final Pattern LABEL = Pattern.compile("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?");

    private ConnectionHostInput() {}

    /** Protocols with separate port fields must never silently discard an explicit port. */
    static String bareHost(String input) {
        String host = input.strip();
        if (host.contains("/") || host.contains("?") || host.contains("#") || host.contains("@")) return "";
        if (host.startsWith("[") && !host.endsWith("]")) return "";
        if (host.contains(":") && host.indexOf(':') == host.lastIndexOf(':')) return "";
        return normalize(host);
    }

    static String normalize(String input) {
        String host = input.strip();
        var scheme = SCHEME.matcher(host);
        int prefix = scheme.find() ? scheme.end() : host.startsWith("//") ? 2 : 0;
        host = host.substring(prefix);
        host = host.split("[/?#]", 2)[0];
        if (prefix > 0 && host.contains("@")) host = host.substring(host.lastIndexOf('@') + 1);
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            if (end < 0 || !validSuffix(host.substring(end + 1))) return "";
            String literal = host.substring(1, end);
            if (prefix > 0) literal = literal.replaceFirst("%25", "%");
            return ipv6(literal);
        }
        int colon = host.indexOf(':');
        if (colon >= 0) {
            if (colon != host.lastIndexOf(':')) return ipv6(host);
            if (!validSuffix(host.substring(colon))) return "";
            host = host.substring(0, colon);
        }
        if (DOTTED_NUMBER.matcher(host).matches()) {
            return IPV4.matcher(host).matches() ? ipv4(host) : "";
        }
        try {
            String ascii = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES);
            String domain = ascii.endsWith(".") ? ascii.substring(0, ascii.length() - 1) : ascii;
            return domain.length() <= 253 && Arrays.stream(domain.split("\\.", -1))
                    .allMatch(label -> LABEL.matcher(label).matches()) ? ascii : "";
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }

    private static String ipv4(String host) {
        var octets = Arrays.stream(host.split("\\.")).map(Integer::parseInt).toList();
        if (octets.stream().anyMatch(octet -> octet > 255)) return "";
        return String.join(".", octets.stream().map(String::valueOf).toList());
    }

    private static boolean validSuffix(String suffix) {
        return suffix.isEmpty() || PORT.matcher(suffix).matches() && Integer.parseInt(suffix.substring(1)) <= 65535;
    }

    private static String ipv6(String host) {
        if (!host.contains(":")) return "";
        try {
            int zoneStart = host.indexOf('%');
            if (zoneStart < 0) {
                InetAddress.ofLiteral(host);
            } else {
                if (!ZONE.matcher(host.substring(zoneStart + 1)).matches()) return "";
                InetAddress.ofLiteral(host.substring(0, zoneStart));
            }
            return host;
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }
}
