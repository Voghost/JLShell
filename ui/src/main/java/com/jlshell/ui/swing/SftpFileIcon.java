package com.jlshell.ui.swing;

import com.jlshell.sftp.model.RemoteFileType;

import javax.swing.Icon;
import java.awt.*;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Local and SFTP listings use the same bundled Nerd Font outlines. No file probing on the EDT. */
enum SftpFileIcon implements Icon {
    FOLDER(0xF07B, ""),
    OPEN_FOLDER(0xF07C, ""),
    LINK(0xF0C1, ""),
    FILE(0xEA7B, ""),
    TEXT(0xF0F6, "txt text rst rtf nfo readme license"),
    LOG(0xE66A, "log out err trace syslog messages dmesg secure kern auth boot syslog-ng"),
    SHELL(0xF120, "sh bash zsh ksh fish csh command .bashrc .bash_profile .zshrc .profile"),
    POWERSHELL(0xE683, "ps1 psm1 psd1 cmd bat"),
    PYTHON(0xE606, "py pyw pyi pyx ipynb"),
    JAVA(0xEDAF, "java jar class war"),
    KOTLIN(0xE634, "kt kts"),
    SCALA(0xE68E, "scala sc sbt"),
    GO(0xE627, "go go.mod go.sum"),
    RUST(0xE68B, "rs"),
    C(0xE61E, "c h"),
    CPP(0xE61D, "cc cpp cxx hpp hxx hh ino cu cuh"),
    CSHARP(0xE648, "cs csx csproj"),
    SWIFT(0xE699, "swift m mm"),
    JAVASCRIPT(0xE60C, "js mjs cjs"),
    TYPESCRIPT(0xE628, "ts cts mts"),
    REACT(0xE625, "jsx tsx"),
    VUE(0xE6A0, "vue"),
    SVELTE(0xE697, "svelte"),
    HTML(0xE736, "html htm xhtml jsp jspx ejs"),
    CSS(0xE614, "css less sass scss styl"),
    PHP(0xE608, "php phtml"),
    RUBY(0xE605, "rb erb gem gemfile rakefile"),
    LUA(0xE620, "lua"),
    DART(0xE64C, "dart"),
    PERL(0xE67E, "pl pm"),
    R(0xE68A, "r rmd"),
    ZIG(0xE6A9, "zig zon"),
    CODE(0xF1C9, "asm s hs elm ex exs clj fs fsx jl ml v vb vbs groovy proto graphql wasm"),
    MARKDOWN(0xE73E, "md markdown mdx"),
    XML(0xE60E, "xml xsd xsl xslt pom"),
    JSON(0xE60B, "json json5 jsonl jsonc ndjson geojson"),
    YAML(0xE6A8, "yaml yml"),
    TOML(0xE6B2, "toml"),
    SETTINGS(0xE615, "ini conf config cfg properties env .env .editorconfig .npmrc service socket timer plist"),
    GIT(0xE65D, "diff patch .gitignore .gitconfig .gitattributes .gitmodules"),
    VIM(0xE62B, "vim .vimrc .viminfo"),
    DOCKER(0xE650, "dockerfile .dockerignore docker-compose.yml docker-compose.yaml"),
    BUILD(0xE673, "makefile mk cmake cmakelists.txt gradle pom.xml jenkinsfile"),
    DATABASE(0xF1C0, "sql db sqlite sqlite3 db3 mdb ddl"),
    LOCK(0xE672, "lock crt cer key pem p12 pfx pub jks id_rsa id_ed25519"),
    IMAGE(0xF1C5, "png jpg jpeg jpe gif bmp tif tiff ico webp avif heic heif raw dng psd apng jxl"),
    SVG(0xE698, "svg svgz"),
    VIDEO(0xE69F, "mp4 mov mkv m4v avi webm flv mpg mpeg wmv rmvb 3gp ogv m3u8 m2ts"),
    AUDIO(0xE638, "mp3 aac ogg opus wav flac alac m4a aiff mid midi wma"),
    ARCHIVE(0xF1C6, "zip rar tar gz tgz bz2 tbz2 xz txz zst zstd 7z lz4 lz cab iso"),
    PDF(0xF1C1, "pdf"),
    DOCUMENT(0xF1C2, "doc docx odt pages"),
    SHEET(0xF1C3, "csv tsv xls xlsx ods numbers"),
    SLIDES(0xF1C4, "ppt pptx odp keynote"),
    FONT(0xE659, "ttf otf woff woff2 ttc"),
    BINARY(0xEAE8, "bin dat exe msi dmg apk deb rpm pkg so dll dylib o a pyc");

    private static final Map<String, SftpFileIcon> TYPES = new HashMap<>();
    private static final java.util.regex.Pattern LOG_FILE = java.util.regex.Pattern.compile(
            "(?:(?:.*[._-])?(?:log|syslog|messages|dmesg)|.*\\.(?:out|err|trace)|secure|kern|auth|boot|syslog-ng)"
                    + "(?:[._-]\\d[\\d._-]*)?(?:\\.txt)?");
    static {
        for (var icon : values()) {
            if (!icon.keys.isEmpty()) for (String key : icon.keys.split(" ")) TYPES.put(key, icon);
        }
    }

    private final char glyph;
    private final String keys;
    private volatile Shape outline;

    SftpFileIcon(int glyph, String keys) {
        this.glyph = (char) glyph;
        this.keys = keys;
    }

    static void prepare(ConnectionIcons.Outlines outlines) {
        for (var icon : values()) icon.outline = outlines.fit(icon.glyph);
    }

    static SftpFileIcon of(String name, RemoteFileType type) {
        if (type == RemoteFileType.DIRECTORY) return FOLDER;
        if (type == RemoteFileType.SYMLINK) return LINK;
        String key = name.toLowerCase(Locale.ROOT);
        var exact = TYPES.get(key);
        if (exact != null) return exact;
        if (key.startsWith(".env.")) return SETTINGS;
        if (key.startsWith("dockerfile.")) return DOCKER;
        int dot = key.lastIndexOf('.');
        SftpFileIcon icon = dot < 0 ? FILE : TYPES.getOrDefault(key.substring(dot + 1), FILE);
        if ((icon == FILE || icon == TEXT) && LOG_FILE.matcher(key).matches()) return LOG;
        return icon;
    }

    @Override public int getIconWidth() { return 16; }
    @Override public int getIconHeight() { return 16; }

    @Override public void paintIcon(Component c, Graphics graphics, int x, int y) {
        var g = (Graphics2D) graphics.create();
        g.translate(x, y);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(SwingTheme.iconColor(c));
        if (outline != null) g.fill(outline);
        else if (this == FOLDER || this == OPEN_FOLDER) new WorkbenchIcon(WorkbenchIcon.Kind.FOLDER).paintIcon(c, g, 0, 0);
        else {
            g.drawRoundRect(3, 2, 10, 12, 2, 2);
            g.drawLine(6, 6, 10, 6);
            g.drawLine(6, 9, 10, 9);
        }
        g.dispose();
    }
}
