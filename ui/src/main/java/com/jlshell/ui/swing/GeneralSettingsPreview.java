package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.FontUtils;
import com.jlshell.ui.theme.AccentColor;
import com.jlshell.ui.theme.AppTheme;
import javax.swing.UIManager;
import java.awt.*;
import java.util.Locale;
import java.util.ResourceBundle;

/** Renders the unsaved UI choices without installing a look and feel or changing the process locale. */
final class GeneralSettingsPreview extends SettingsPreview {
    private boolean light;
    private Color accent, selection;
    private Font sampleFont;
    private ResourceBundle words;

    GeneralSettingsPreview() { setName("settings.fontPreview"); }

    void update(SwingSettingsGeneralPage.Values values) {
        light = "LIGHT".equals(values.theme());
        AccentColor selected = values.accent() == null ? AccentColor.SKY : values.accent();
        accent = Color.decode(selected.color());
        selection = Color.decode(selected.subtleColor(light ? AppTheme.LIGHT : AppTheme.DARK));
        Locale locale = "zh_CN".equals(values.language()) ? Locale.CHINA : Locale.ROOT;
        words = ResourceBundle.getBundle("i18n/messages", locale);
        Font system = UIManager.getLookAndFeelDefaults().getFont("defaultFont");
        if (system == null) system = UIManager.getFont("Label.font");
        String family = values.fontFamily();
        sampleFont = family == null || family.isBlank() || "System".equalsIgnoreCase(family)
                ? system.deriveFont(Font.PLAIN, values.fontSize())
                : FontUtils.getCompositeFont(family, Font.PLAIN, values.fontSize());
        revalidate();
        repaint();
    }

    @Override public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(sampleFont);
        return new Dimension(320, 2 * INSET + titleHeight(metrics) + 20 + 3 * (metrics.getHeight() + 10));
    }

    @Override void paintSample(Graphics2D g, int width, int height) {
        g.setFont(sampleFont);
        FontMetrics fm = g.getFontMetrics();
        int bar = titleHeight(fm);
        Color text = new Color(light ? 0x1E1F22 : 0xD1D3DA);
        Color muted = new Color(light ? 0x60646D : 0xA7ABB5);
        g.setColor(light ? new Color(248, 250, 255, 236) : new Color(31, 33, 40, 236));
        g.fillRect(0, 0, width, height);
        dots(g, text, bar / 2);
        int x = 56, y = baseline(fm, bar / 2);
        g.setFont(sampleFont.deriveFont(Font.BOLD));
        g.setColor(text);
        g.drawString("JLShell", x, y);
        x += g.getFontMetrics().stringWidth("JLShell") + 24;
        g.setFont(sampleFont);
        for (String key : new String[]{"menu.file", "menu.view", "menu.settings", "menu.help"}) {
            String title = words.getString(key);
            int size = fm.stringWidth(title);
            if (x + size + 12 > width) break;
            g.drawString(title, x, y);
            x += size + 22;
        }

        int row = (height - bar - 20) / 3;
        int first = baseline(fm, bar + 10 + row / 2);
        int side = Math.max(fm.stringWidth(words.getString("connection.type.localShell")),
                fm.stringWidth(words.getString("sidebar.connections"))) + 50;
        side = Math.max(side, width / 4);
        if (width - side < fm.stringWidth("demo@web-01:22") + 44) side = 0;
        if (side > 0) {
            g.setColor(new Color(light ? 0xEEF0F6 : 0x191A1D));
            g.fillRect(0, bar, side, height - bar);
            g.setColor(muted);
            g.drawString(words.getString("sidebar.connections"), 16, first);
            g.setColor(selection);
            g.fillRoundRect(8, bar + 11 + row, side - 16, row - 2, 10, 10);
            g.setColor(accent);
            g.fillRoundRect(8, bar + 11 + row, 4, row - 2, 4, 4);
            g.setColor(text);
            g.drawString("web-01", 24, first + row);
            g.drawString(words.getString("connection.type.localShell"), 24, first + 2 * row);
        }
        g.setColor(new Color(light ? 0xFFFFFF : 0x1E1F22));
        g.fillRect(side, bar, width - side, height - bar);
        x = side + 18;
        g.setColor(text);
        g.setFont(sampleFont.deriveFont(Font.BOLD));
        g.drawString("web-01", x, first);
        int status = x + g.getFontMetrics().stringWidth("web-01") + 18;
        g.setFont(sampleFont);
        g.setColor(new Color(light ? 0x168456 : 0x66D8A5));
        g.fillOval(status, bar + 10 + row / 2 - 4, 8, 8);
        g.setColor(muted);
        g.drawString(words.getString("statusbar.connected"), status + 14, first);
        String host = words.getString("connection.host"), user = words.getString("connection.username");
        int valueX = x + Math.max(fm.stringWidth(host), fm.stringWidth(user)) + 20;
        if (valueX + fm.stringWidth("web-01.local:22") + 14 <= width) {
            g.drawString(host, x, first + row);
            g.drawString(user, x, first + 2 * row);
            g.setColor(text);
            g.drawString("web-01.local:22", valueX, first + row);
            g.drawString("demo", valueX, first + 2 * row);
        } else {
            g.drawString("SSH", x, first + row);
            g.setColor(text);
            g.drawString("demo@web-01:22", x, first + 2 * row);
        }
        g.setColor(accent);
        g.fillRoundRect(side, bar, width - side, 2, 2, 2);
    }
}
