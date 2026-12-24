package com.jlshell.ui.swing;

import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.model.TerminalSelectionStyle;
import com.jlshell.terminal.support.TerminalFontResolver;
import javax.swing.UIManager;
import java.awt.*;
import java.awt.font.TextAttribute;
import java.util.Map;

/** Both terminal samples use the draft palette, cell metrics and CJK resolver. */
final class TerminalFontPreview extends SettingsPreview {
    private final boolean palette;
    private TerminalColorScheme scheme;
    private TerminalSelectionStyle selectionStyle = TerminalSelectionStyle.SOFT;
    private FontProfile profile;
    private Font latin, chinese;
    private int lineHeight;

    TerminalFontPreview(FontProfile profile, TerminalColorScheme scheme, boolean palette) {
        this.palette = palette;
        setName(palette ? "terminal.palettePreview" : "settings-terminal-preview");
        setProfile(profile);
        update(scheme);
    }

    void update(TerminalColorScheme scheme) {
        this.scheme = scheme;
        repaint();
    }

    void setSelectionStyle(TerminalSelectionStyle style) {
        selectionStyle = style;
        repaint();
    }

    void setProfile(FontProfile profile) {
        if (profile.equals(this.profile)) return;
        this.profile = profile;
        latin = TerminalFontResolver.resolve(profile, 'W', Font.PLAIN);
        if (profile.ligaturesEnabled()) latin = latin.deriveFont(Map.of(TextAttribute.LIGATURES, TextAttribute.LIGATURES_ON));
        chinese = TerminalFontResolver.resolve(profile, '终', Font.PLAIN);
        lineHeight = Math.max(1, (int) Math.ceil(getFontMetrics(latin).getHeight() * profile.lineSpacing()));
        putClientProperty("terminal.previewProfile", profile);
        putClientProperty("terminal.previewLineHeight", lineHeight);
        revalidate();
        repaint();
    }

    private Font titleFont() { return UIManager.getFont("Label.font").deriveFont(Font.BOLD, 12f); }

    @Override public Dimension getPreferredSize() {
        int lines = palette ? 2 : Math.clamp(140 / lineHeight, 3, 5);
        return new Dimension(240, 2 * INSET + titleHeight(getFontMetrics(titleFont()))
                + lines * lineHeight + (palette ? 48 : 24));
    }

    @Override void paintSample(Graphics2D g, int width, int height) {
        g.setColor(scheme.isLight() ? new Color(255, 255, 255, 145) : new Color(37, 40, 44, 98));
        g.fillRect(0, 0, width, height);
        g.setColor(scheme.glassTint());
        g.fillRect(0, 0, width, height);
        g.setFont(titleFont());
        FontMetrics fm = g.getFontMetrics();
        int bar = titleHeight(fm);
        g.setColor(scheme.isLight() ? new Color(0, 0, 0, 12) : new Color(255, 255, 255, 18));
        g.fillRect(0, 0, width, bar);
        dots(g, scheme.foreground(), bar / 2);
        g.setColor(scheme.foreground());
        g.drawString(scheme.name(), Math.max(52, (width - fm.stringWidth(scheme.name())) / 2), baseline(fm, bar / 2));
        if (palette) {
            Color[] colors = scheme.ansiColors();
            for (int i = 0; i < colors.length; i++) {
                int start = i * (width - 28) / colors.length, end = (i + 1) * (width - 28) / colors.length;
                g.setColor(colors[i]);
                g.fillRoundRect(14 + start, height - 26, end - start - 3, 12, 6, 6);
            }
        }

        g.setFont(latin);
        int cell = g.getFontMetrics().charWidth('W');
        int columns = (width - 28) / Math.max(1, cell);
        int lines = palette ? 2 : Math.clamp((height - bar - 24) / lineHeight, 3, 5);
        int top = bar + (height - bar - (palette ? 24 : 0) - lines * lineHeight) / 2;
        int y = baseline(g.getFontMetrics(), top + lineHeight / 2);
        String prompt = columns >= 22 ? "demo@web-01" : "~";
        int x = fragment(g, prompt, scheme.green(), 14, y);
        x = fragment(g, " $ ", scheme.foreground(), x, y);
        String command = columns >= 22 ? "ls -la" : "ls";
        var colors = selectionStyle.colors(scheme);
        g.setColor(colors.background());
        g.fillRect(x, top, g.getFontMetrics().stringWidth(command), lineHeight);
        fragment(g, command, colors.foreground(), x, y);
        y += lineHeight;
        if (palette || lines >= 4) {
            x = fragment(g, "src/  ", scheme.blue(), 14, y);
            if (columns >= 30) x = fragment(g, "docs/  ", scheme.cyan(), x, y);
            fragment(g, columns >= 15 ? "README.md" : "demo", scheme.foreground(), x, y);
            y += lineHeight;
        }
        if (!palette) {
            g.setFont(chinese);
            fragment(g, "终端", scheme.cyan(), 14, y);
            g.setFont(latin);
            fragment(g, columns >= 22 ? "AaBb 0123  => !=" : "=> !=", scheme.foreground(), 14 + 5 * cell, y);
            y += lineHeight;
            if (lines == 5) {
                fragment(g, columns >= 18 ? "->  <=  >=  &&  ||" : "-> <= >=", scheme.yellow(), 14, y);
                y += lineHeight;
            }
            x = fragment(g, prompt, scheme.green(), 14, y);
            x = fragment(g, " $ ", scheme.foreground(), x, y);
            g.setColor(scheme.cursorColor());
            g.fillRect(x, y - g.getFontMetrics().getAscent(), cell, g.getFontMetrics().getHeight());
        }
    }

    private static int fragment(Graphics2D g, String text, Color color, int x, int y) {
        g.setColor(color);
        g.drawString(text, x, y);
        return x + g.getFontMetrics().stringWidth(text);
    }
}
