package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.model.ConnectionProfile;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.swing.Icon;

/** 仅用于展示。识别本地已有的系统信息和连接备注，不访问目标主机。 */
public enum ConnectionSystem {
    MACOS("macOS", '\uF302'),
    WINDOWS("Windows", '\uF17A'),
    UBUNTU("Ubuntu", '\uF31B'),
    DEBIAN("Debian", '\uF306'),
    ARCH("Arch Linux", '\uF303'),
    CENTOS("CentOS", '\uF304'),
    FEDORA("Fedora", '\uF30A'),
    ALPINE("Alpine Linux", '\uF300'),
    RED_HAT("Red Hat", '\uF316'),
    OPENSUSE("openSUSE", '\uF314'),
    FREEBSD("FreeBSD", '\uF30C'),
    ROCKY("Rocky Linux", '\uF32B'),
    ALMA("AlmaLinux", '\uF31D'),
    MINT("Linux Mint", '\uF30E'),
    MANJARO("Manjaro", '\uF312'),
    DEEPIN("Deepin", '\uF321'),
    KALI("Kali Linux", '\uF327'),
    LINUX("Linux", '\uF31A'),
    UNKNOWN("", '\0');

    private static final Pattern WORD = Pattern.compile("[a-z]+");
    private final String label;
    final char glyph;
    final String key;

    ConnectionSystem(String label, char glyph) {
        this.label = label;
        this.glyph = glyph;
        this.key = name().toLowerCase(Locale.ROOT);
    }

    public String label() { return label; }
    public Icon icon() { return ConnectionIcons.icon("", this); }
    public static void prepareIcons() { ConnectionIcons.prepareIcons(); }

    public static ConnectionSystem guess(ConnectionProfile profile) {
        if (profile == null) return UNKNOWN;
        if (profile.connectionType() == ConnectionType.LOCAL_SHELL) return detect(System.getProperty("os.name"));
        return detect(String.join(" ", String.join(" ", profile.tags()), profile.displayName(),
                profile.host(), profile.description()));
    }

    /** 按单词匹配，允许版本号、主机名分隔符和中英文混排，防止 archive、darwin 等误判。 */
    public static ConnectionSystem detect(String hint) {
        if (hint == null || hint.isBlank()) return UNKNOWN;
        var words = WORD.matcher(hint.toLowerCase(Locale.ROOT));
        String previous = "";
        ConnectionSystem fallback = UNKNOWN;
        while (words.find()) {
            String word = words.group();
            var system = switch (word) {
                case "macos", "macosx", "darwin", "osx", "mac", "macbook", "macmini", "imac" -> MACOS;
                case "x" -> previous.equals("os") ? MACOS : UNKNOWN;
                case "windows", "windowsserver", "win", "winserver", "winnt" -> WINDOWS;
                case "ubuntu", "ubuntuserver", "kubuntu", "xubuntu", "lubuntu" -> UBUNTU;
                case "debian", "debain" -> DEBIAN;
                case "archlinux", "arch" -> ARCH;
                case "centos", "centosstream" -> CENTOS;
                case "os" -> previous.equals("cent") ? CENTOS : UNKNOWN;
                case "fedora", "fedoralinux" -> FEDORA;
                case "alpine", "alpinelinux" -> ALPINE;
                case "rhel", "redhat" -> RED_HAT;
                case "hat" -> previous.equals("red") ? RED_HAT : UNKNOWN;
                case "opensuse", "suse", "sles" -> OPENSUSE;
                case "freebsd" -> FREEBSD;
                case "rocky", "rockylinux" -> ROCKY;
                case "alma", "almalinux" -> ALMA;
                case "mint", "linuxmint" -> MINT;
                case "manjaro" -> MANJARO;
                case "deepin" -> DEEPIN;
                case "kali", "kalilinux" -> KALI;
                case "linux" -> LINUX;
                default -> UNKNOWN;
            };
            // 系统信息可能先给出内核名，再给出发行版，例如 Linux ... Ubuntu。
            if (system == LINUX) fallback = LINUX;
            else if (system != UNKNOWN) return system;
            previous = word;
        }
        return fallback;
    }
}
