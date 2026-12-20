package com.jlshell.terminal.model;

import java.awt.Color;

/** The preview and the live terminal use the same opaque, contrast-checked selection. */
public enum TerminalSelectionStyle {
    SOFT, SCHEME, INVERSE;

    public record Colors(Color foreground, Color background) {}

    public Colors colors(TerminalColorScheme scheme) {
        if (this == INVERSE) return new Colors(scheme.background(), scheme.foreground());
        Color background = this == SCHEME ? scheme.selectionBackground() : softBackground(scheme);
        Color foreground = this == SCHEME ? scheme.selectionForeground() : scheme.foreground();
        double bg = TerminalColorScheme.luminance(background) + .05;
        double fg = TerminalColorScheme.luminance(foreground) + .05;
        if (Math.max(bg, fg) < 4.5 * Math.min(bg, fg)) {
            foreground = bg / .05 > 1.05 / bg ? Color.BLACK : Color.WHITE;
        }
        return new Colors(foreground, background);
    }

    private static Color softBackground(TerminalColorScheme scheme) {
        Color base = scheme.glassBackground();
        boolean light = scheme.isLight();
        Color blue = light ? new Color(0x3574f0) : new Color(0x689dff);
        int weight = light ? 28 : 40;
        return new Color(mix(base.getRed(), blue.getRed(), weight),
                mix(base.getGreen(), blue.getGreen(), weight),
                mix(base.getBlue(), blue.getBlue(), weight));
    }

    private static int mix(int base, int tint, int weight) {
        return (base * (100 - weight) + tint * weight + 50) / 100;
    }
}
