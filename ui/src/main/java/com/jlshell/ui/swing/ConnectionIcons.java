package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.support.BundledFontLoader;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.swing.DefaultListCellRenderer;
import javax.swing.Icon;
import javax.swing.JComboBox;
import javax.swing.JList;

/** 连接列表和编辑器共用的内置图标。空键代表自动识别，手选图标不改变实际系统信息。 */
public final class ConnectionIcons {
    private static final Icon SERVER = new WorkbenchIcon(WorkbenchIcon.Kind.SERVER);
    private static final Map<String, Symbol> SYMBOLS = new LinkedHashMap<>();
    private static boolean prepared;

    static {
        SYMBOLS.put("", new Symbol('\uEC10'));
        SYMBOLS.put("server", new Symbol(SERVER));
        SYMBOLS.put("terminal", new Symbol(new WorkbenchIcon(WorkbenchIcon.Kind.TERMINAL)));
        SYMBOLS.put("computer", new Symbol(new WorkbenchIcon(WorkbenchIcon.Kind.COMPUTER)));
        SYMBOLS.put("database", new Symbol('\uF472'));
        SYMBOLS.put("cloud", new Symbol('\uF4AC'));
        SYMBOLS.put("container", new Symbol('\uF4B7'));
        SYMBOLS.put("network", new Symbol('\uEF09'));
        SYMBOLS.put("storage", new Symbol('\uF0A0'));
        SYMBOLS.put("web", new Symbol('\uF484'));
        SYMBOLS.put("security", new Symbol('\uF511'));
        SYMBOLS.put("docker", new Symbol("Docker", '\uF308', SERVER));
        for (var system : ConnectionSystem.values()) {
            if (system != ConnectionSystem.UNKNOWN) {
                SYMBOLS.put(system.key, new Symbol(system.label(), system.glyph, SERVER));
            }
        }
    }

    private ConnectionIcons() {}

    public static Icon icon(String iconKey, ConnectionSystem detected) {
        if (iconKey != null && !iconKey.isEmpty()) {
            var override = SYMBOLS.get(iconKey);
            if (override != null) return override.icon;
        }
        return detected == null || detected == ConnectionSystem.UNKNOWN ? SERVER : SYMBOLS.get(detected.key).icon;
    }

    /** Shared by the connection editor, sidebar and welcome page. */
    public static Icon protocol(ConnectionType type, String extensionId) {
        return switch (type) {
            case SSH -> icon("security", null);
            case TELNET -> icon("network", null);
            case RSH -> new WorkbenchIcon(WorkbenchIcon.Kind.SERVER);
            case SERIAL -> new WorkbenchIcon(WorkbenchIcon.Kind.PLUGIN);
            case LOCAL_SHELL -> new WorkbenchIcon(WorkbenchIcon.Kind.TERMINAL);
            case WSL -> icon("windows", null);
            case EXTENSION -> switch (extensionId) {
                case "rdp" -> new WorkbenchIcon(WorkbenchIcon.Kind.COMPUTER);
                case "xdmcp" -> new WorkbenchIcon(WorkbenchIcon.Kind.LAYOUT);
                case "vnc" -> new WorkbenchIcon(WorkbenchIcon.Kind.MONITOR);
                case "ftp" -> icon("storage", null);
                case "sftp" -> new WorkbenchIcon(WorkbenchIcon.Kind.SSH);
                case "file" -> new WorkbenchIcon(WorkbenchIcon.Kind.FOLDER);
                case "browser" -> icon("web", null);
                case "mosh" -> icon("network", null);
                case "s3" -> icon("cloud", null);
                default -> new WorkbenchIcon(WorkbenchIcon.Kind.PLUGIN);
            };
        };
    }

    public static JComboBox<String> selector(String initialKey, I18nService i18n) {
        var box = new JComboBox<>(SYMBOLS.keySet().toArray(String[]::new));
        box.setMaximumRowCount(10);
        box.setSelectedItem(SYMBOLS.containsKey(initialKey) ? initialKey : "");
        box.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                    boolean selected, boolean focus) {
                String key = value instanceof String text && SYMBOLS.containsKey(text) ? text : "";
                var symbol = SYMBOLS.get(key);
                String name = symbol.name != null ? symbol.name
                        : i18n.get("connection.iconChoice." + (key.isEmpty() ? "auto" : key));
                super.getListCellRendererComponent(list, name, index, selected, focus);
                setIcon(symbol.icon);
                setIconTextGap(8);
                return this;
            }
        });
        return box;
    }

    public static String selectedKey(JComboBox<String> box) {
        return box.getSelectedItem() instanceof String key && SYMBOLS.containsKey(key) ? key : "";
    }

    /** 在后台预热一次。绘制只读取缓存的矢量轮廓，换肤时按新主题着色。 */
    static synchronized void prepareIcons() {
        if (prepared) return;
        var font = BundledFontLoader.regularFont(64);
        if (Font.DIALOG.equals(font.getFamily(Locale.ROOT))) return;
        var context = new FontRenderContext(null, true, true);
        var icons = new Outlines(font, context);
        for (var symbol : SYMBOLS.values()) {
            var shape = icons.fit(symbol.glyph);
            if (shape != null) symbol.icon = new GlyphIcon(shape);
        }
        SftpFileIcon.prepare(icons);
        prepared = true;
    }

    /** 连接和文件列表共用同一套 16px 图标网格。 */
    record Outlines(Font font, FontRenderContext context) {
        Shape fit(char glyph) {
            if (glyph == 0 || !font.canDisplay(glyph)) return null;
            Shape shape = font.createGlyphVector(context, new char[]{glyph}).getOutline();
            var bounds = shape.getBounds2D();
            if (bounds.isEmpty()) return null;
            double scale = 14 / Math.max(bounds.getWidth(), bounds.getHeight());
            var fit = AffineTransform.getTranslateInstance(8, 8);
            fit.scale(scale, scale);
            fit.translate(-bounds.getCenterX(), -bounds.getCenterY());
            return fit.createTransformedShape(shape);
        }
    }

    private static final class Symbol {
        final String name;
        final char glyph;
        volatile Icon icon;

        Symbol(Icon icon) { this(null, '\0', icon); }
        Symbol(char glyph) { this(null, glyph, SERVER); }
        Symbol(String name, char glyph, Icon icon) {
            this.name = name;
            this.glyph = glyph;
            this.icon = icon;
        }
    }

    private record GlyphIcon(Shape shape) implements Icon {
        public int getIconWidth() { return 16; }
        public int getIconHeight() { return 16; }

        @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
            var g = (Graphics2D) graphics.create();
            try {
                g.translate(x, y);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(SwingTheme.iconColor(component));
                g.fill(shape);
            } finally {
                g.dispose();
            }
        }
    }
}
