package com.jlshell.ui.swing;

import com.jlshell.ui.theme.AccentColor;
import com.jlshell.ui.theme.AppTheme;
import java.awt.*;
import java.util.Locale;
import java.util.ResourceBundle;

/** Renders the unsaved UI choices without installing a look and feel or changing the process locale. */
final class GeneralSettingsPreview extends SettingsPreview {
    private static final String ENDPOINT = "10.0.0.8:22";
    private boolean light;
    private Color accent, selection;
    private Font sampleFont;
    private SidebarLayout sidebarLayout;
    private ResourceBundle words;

    GeneralSettingsPreview() { setName("settings.fontPreview"); }

    void update(SwingSettingsGeneralPage.Values values) {
        light = "LIGHT".equals(values.theme());
        AccentColor selected = values.accent() == null ? AccentColor.SKY : values.accent();
        accent = Color.decode(selected.color());
        selection = Color.decode(selected.subtleColor(light ? AppTheme.LIGHT : AppTheme.DARK));
        Locale locale = "zh_CN".equals(values.language()) ? Locale.CHINA : Locale.ROOT;
        words = ResourceBundle.getBundle("i18n/messages", locale);
        sampleFont = SwingTheme.resolveFont(values.fontFamily(), values.fontSize());
        sidebarLayout = values.sidebarLayout();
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
        Color muted = new Color(light ? 0x60646D : 0x9FA2A8);
        g.setColor(light ? new Color(248, 250, 255, 236) : new Color(0x25282C));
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
        int side = paintConnections(g, width, bar, row, first, text, muted);
        if (side == width) return;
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
        if (valueX + fm.stringWidth(ENDPOINT) + 14 <= width) {
            g.drawString(host, x, first + row);
            g.drawString(user, x, first + 2 * row);
            g.setColor(text);
            g.drawString(ENDPOINT, valueX, first + row);
            g.drawString("demo", valueX, first + 2 * row);
        } else {
            g.drawString("SSH", x, first + row);
            g.setColor(text);
            g.drawString("demo@" + ENDPOINT, x, first + 2 * row);
        }
        g.setColor(accent);
        g.fillRoundRect(side, bar, width - side, 2, 2, 2);
    }

    private int paintConnections(Graphics2D g, int width, int bar, int row, int first, Color text, Color muted) {
        String title = words.getString("sidebar.connections");
        String detail = "SSH · " + ENDPOINT;
        Font caption = sampleFont.deriveFont(Math.max(8f, sampleFont.getSize2D() - 2));
        FontMetrics fm = g.getFontMetrics(), small = g.getFontMetrics(caption);
        int side = Math.max(width / 3, Math.max(fm.stringWidth(title) + 32, small.stringWidth(detail) + 44));
        if (width - side < fm.stringWidth("demo@" + ENDPOINT) + 44) side = width;
        g.setColor(new Color(light ? 0xEEF0F6 : 0x191A1D));
        g.fillRect(0, bar, side, 3 * row + 20);
        g.setColor(muted);
        g.drawString(title, 16, first);
        int selected = sidebarLayout == SidebarLayout.GROUPED ? 2 : 1;
        int top = bar + 11 + selected * row;
        int height = (sidebarLayout == SidebarLayout.DETAIL ? 2 * row : row) - 2;
        g.setColor(selection);
        g.fillRoundRect(8, top, side - 16, height, 10, 10);
        g.setColor(text);
        g.drawString("web-01", 24, first + selected * row + (sidebarLayout == SidebarLayout.DETAIL ? 4 : 0));
        if (sidebarLayout == SidebarLayout.COMPACT) g.drawString("desk-02", 24, first + 2 * row);
        g.setColor(muted);
        g.setFont(caption);
        switch (sidebarLayout) {
            case COMPACT -> {
                g.drawString("SSH", side - 18 - small.stringWidth("SSH"), first + row);
                g.drawString("RDP", side - 18 - small.stringWidth("RDP"), first + 2 * row);
            }
            case DETAIL -> g.drawString(detail, 24, first + 2 * row - 4);
            case GROUPED -> {
                int y = bar + 10 + row + row / 2;
                g.drawLine(17, y - 2, 20, y + 1);
                g.drawLine(20, y + 1, 23, y - 2);
                g.drawString("SSH  1", 30, first + row);
                g.setColor(selection);
                g.drawLine(40 + small.stringWidth("SSH  1"), y, side - 16, y);
            }
        }
        g.setFont(sampleFont);
        return side;
    }
}
