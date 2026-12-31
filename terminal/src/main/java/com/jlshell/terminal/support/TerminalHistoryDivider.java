package com.jlshell.terminal.support;

import com.jlshell.terminal.model.TerminalHistory;

import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Function;

/** One visual row, measured in viewport pixels, shared by live scrollback and the offline transcript. */
public final class TerminalHistoryDivider {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);
    private final String timestamp;
    private final String duration;

    public TerminalHistoryDivider(TerminalHistory.Session session) {
        long start = session.disconnectedAt();
        timestamp = start > 0 ? STAMP.format(Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault())) : "";
        long seconds = (session.resumedAt() - start) / 1000;
        duration = start > 0 && session.resumedAt() >= start
                ? String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) : "";
    }

    public void paint(Graphics2D graphics, int x, int y, int width, int height, Color foreground,
                      float fontSize, Function<String, String> i18n) {
        if (width <= 0 || height <= 0) return;
        var g = (Graphics2D) graphics.create(x, y, width, height);
        try {
            int mid = height / 2;
            var rule = new Color(foreground.getRed(), foreground.getGreen(), foreground.getBlue(), 64);
            if (timestamp.isEmpty()) {
                g.setColor(rule);
                g.fillRect(0, mid, width, 1);
                return;
            }
            if (g.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING) == RenderingHints.VALUE_TEXT_ANTIALIAS_DEFAULT) {
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            }
            Font uiFont = UIManager.getFont("Label.font");
            float size = Math.min(fontSize - 1, height * .76f);
            g.setFont(uiFont.deriveFont(Font.PLAIN, Math.max(1, size)));
            var metrics = g.getFontMetrics();
            String label = "";
            String date = i18n.apply("terminal.history.offline") + " " + timestamp;
            String full = duration.isEmpty() ? date : date + "  ·  " + i18n.apply("terminal.history.duration") + " " + duration;
            for (String option : new String[]{full, date, timestamp, timestamp.substring(11), timestamp.substring(11, 16)}) {
                if (metrics.stringWidth(option) + 32 <= width) {
                    label = option;
                    break;
                }
            }
            g.setColor(rule);
            if (label.isEmpty()) {
                g.fillRect(0, mid, width, 1);
                return;
            }
            int side = (width - metrics.stringWidth(label)) / 2;
            int gap = Math.min(12, side / 2);
            g.fillRect(0, mid, side - gap, 1);
            g.fillRect(width - side + gap, mid, side - gap, 1);
            g.setColor(new Color(foreground.getRed(), foreground.getGreen(), foreground.getBlue(), 204));
            g.drawString(label, side, (height + metrics.getAscent() - metrics.getDescent()) / 2);
        } finally {
            g.dispose();
        }
    }
}
