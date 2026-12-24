package com.jlshell.terminal.model;

import java.awt.Color;

/**
 * 终端颜色方案。
 * 设计为普通模型而非枚举，便于后续接入自定义主题。
 * 包含 16 色 ANSI 调色板、光标色、特殊颜色和透明度。
 */
public record TerminalColorScheme(
        String name,
        Color background,
        Color foreground,
        Color cursorColor,
        Color selectionBackground,
        Color selectionForeground,
        Color hyperlinkColor,
        Color searchMatchBackground,
        Color searchMatchForeground,
        Color black,
        Color red,
        Color green,
        Color yellow,
        Color blue,
        Color purple,
        Color cyan,
        Color white,
        Color brightBlack,
        Color brightRed,
        Color brightGreen,
        Color brightYellow,
        Color brightBlue,
        Color brightPurple,
        Color brightCyan,
        Color brightWhite,
        double opacity
) {

    // Preserve the stored name when updating the built-in palette.
    private static final String DARK_NAME = "JLShell Bright";
    private static final Color DARK_BACKGROUND = new Color(0x1e1f22);

    public TerminalColorScheme {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (background == null || foreground == null || cursorColor == null
                || selectionBackground == null || selectionForeground == null
                || hyperlinkColor == null || searchMatchBackground == null || searchMatchForeground == null
                || black == null || red == null || green == null || yellow == null
                || blue == null || purple == null || cyan == null || white == null
                || brightBlack == null || brightRed == null || brightGreen == null || brightYellow == null
                || brightBlue == null || brightPurple == null || brightCyan == null || brightWhite == null) {
            throw new IllegalArgumentException("terminal color scheme colors must not be null");
        }
        if (!Double.isFinite(opacity) || opacity < 0.0 || opacity > 1.0) {
            throw new IllegalArgumentException("opacity must be between 0.0 and 1.0");
        }
    }

    /**
     * 返回 16 色 ANSI 调色板，索引 0-15 对应标准 ANSI 顺序。
     */
    public Color[] ansiColors() {
        return new Color[]{
                black, red, green, yellow, blue, purple, cyan, white,
                brightBlack, brightRed, brightGreen, brightYellow,
                brightBlue, brightPurple, brightCyan, brightWhite
        };
    }

    /** Classify built-in and custom schemes by their actual background, independent of name. */
    public boolean isLight() {
        return luminance(background) > .5;
    }

    static double luminance(Color background) {
        double luminance = 0;
        int[] channels = {background.getRed(), background.getGreen(), background.getBlue()};
        double[] weights = {.2126, .7152, .0722};
        for (int i = 0; i < channels.length; i++) {
            double c = channels[i] / 255.0;
            luminance += weights[i] * (c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4));
        }
        return luminance;
    }

    /** 终端和各处预览共用的合成色，不改写原始配色和透明度设置。 */
    public Color glassTint() {
        if (opacity >= 1) return background;
        Color base = glassBackground();
        double requested = (1 - opacity) * 100;
        double transmission = isDefaultDark()
                ? GlassTransparency.darkSurfacePercent(requested, GlassTransparency.MAX_TERMINAL)
                : GlassTransparency.effectivePercent(requested, GlassTransparency.MAX_TERMINAL);
        int alpha = (int) Math.round(255 * (1 - transmission / 100));
        return new Color(base.getRed(), base.getGreen(), base.getBlue(), alpha);
    }

    private boolean isDefaultDark() {
        return DARK_NAME.equals(name) && DARK_BACKGROUND.equals(background);
    }

    /** 仅用于毛玻璃合成的底色。 */
    public Color glassBackground() {
        // The default charcoal palette uses transparency alone. Keep the tint of other schemes.
        if (opacity >= 1 || isDefaultDark() || isLight()) return background;
        int r = background.getRed(), g = background.getGreen(), b = background.getBlue();
        // 只压低三通道共有的灰度，最大取 25，避免自定义主题过度偏蓝。
        double neutral = Math.min(25, Math.min(r, Math.min(g, b))) * Math.min(1, (1 - opacity) / .25);
        return new Color(r - (int) Math.round(neutral * .68),
                g - (int) Math.round(neutral * .48), b - (int) Math.round(neutral * .24));
    }

    public TerminalColorScheme withOpacity(double value) {
        return new TerminalColorScheme(name, background, foreground, cursorColor, selectionBackground, selectionForeground,
                hyperlinkColor, searchMatchBackground, searchMatchForeground, black, red, green, yellow, blue, purple,
                cyan, white, brightBlack, brightRed, brightGreen, brightYellow, brightBlue, brightPurple, brightCyan, brightWhite, value);
    }

    public static TerminalColorScheme dark() {
        return new TerminalColorScheme(
                DARK_NAME,
                DARK_BACKGROUND,
                new Color(0xd1d2d5),
                new Color(0xe8e9ec),
                new Color(0x2e436e),
                new Color(0xf5f6f8),
                new Color(0x69a5ff),
                new Color(0xf2c55c),
                new Color(0x1e1f22),
                // ANSI 0–15
                new Color(0x141517),
                new Color(0xf16c75),
                new Color(0x6fbd82),
                new Color(0xe6b661),
                new Color(0x6e9fff),
                new Color(0xc48ae8),
                new Color(0x55c4c1),
                new Color(0xc8cad0),
                new Color(0x888d96),
                new Color(0xff9690),
                new Color(0x90d6aa),
                new Color(0xffd580),
                new Color(0x96baff),
                new Color(0xdba9ff),
                new Color(0x7addda),
                new Color(0xf5f6f8),
                1.0
        );
    }

    public static TerminalColorScheme light() {
        return new TerminalColorScheme(
                "light",
                new Color(0xf8, 0xfa, 0xfc),
                new Color(0x1f, 0x29, 0x37),
                new Color(0x1f, 0x29, 0x37),
                new Color(0xbf, 0xdb, 0xfe),
                new Color(0x11, 0x18, 0x27),
                new Color(0x03, 0x66, 0xd6),
                new Color(0xfd, 0xe0, 0x47),
                new Color(0x11, 0x18, 0x27),
                // 16 ANSI colors — XTERM defaults
                new Color(0x00, 0x00, 0x00),
                new Color(0xcd, 0x00, 0x00),
                new Color(0x00, 0xcd, 0x00),
                new Color(0xcd, 0xcd, 0x00),
                new Color(0x1e, 0x90, 0xff),
                new Color(0xcd, 0x00, 0xcd),
                new Color(0x00, 0xcd, 0xcd),
                new Color(0xe5, 0xe5, 0xe5),
                new Color(0x4c, 0x4c, 0x4c),
                new Color(0xff, 0x00, 0x00),
                new Color(0x00, 0xff, 0x00),
                new Color(0xff, 0xff, 0x00),
                new Color(0x46, 0x82, 0xb4),
                new Color(0xff, 0x00, 0xff),
                new Color(0x00, 0xff, 0xff),
                new Color(0xff, 0xff, 0xff),
                1.0
        );
    }
}
