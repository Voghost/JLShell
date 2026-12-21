package com.jlshell.ui.theme;

import com.jlshell.core.service.AppSettingsService;

/** Shared window material. The terminal keeps its own colour and opacity. */
public record GlassStyle(int chromeTransparency, int menuTransparency, int strength) {
    public static final int SOFT = 0, STANDARD = 1, STRONG = 2;
    public static final int MAX_CHROME = 85, MAX_MENU = 80;
    static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Windows");
    public static final GlassStyle DEFAULT = defaultStyle(WINDOWS);

    static GlassStyle defaultStyle(boolean windows) {
        return windows ? new GlassStyle(16, 12, STANDARD) : new GlassStyle(24, 22, STANDARD);
    }

    private static final String CHROME = "ui.chrome.transparency";
    private static final String MENU = "ui.menu.transparency";
    private static final String STRENGTH = "ui.glass.strength";

    public GlassStyle {
        chromeTransparency = Math.clamp(chromeTransparency, 0, MAX_CHROME);
        menuTransparency = Math.clamp(menuTransparency, 0, MAX_MENU);
        if (strength < SOFT || strength > STRONG) strength = STANDARD;
    }

    static GlassStyle load(AppSettingsService settings) {
        return new GlassStyle(read(settings, CHROME, MAX_CHROME, DEFAULT.chromeTransparency),
                read(settings, MENU, MAX_MENU, DEFAULT.menuTransparency),
                read(settings, STRENGTH, STRONG, STANDARD));
    }

    private static int read(AppSettingsService settings, String key, int max, int fallback) {
        try {
            int value = Integer.parseInt(settings.get(key, ""));
            return value >= 0 && value <= max ? value : fallback;
        } catch (NumberFormatException invalid) { return fallback; }
    }

    void saveChanges(AppSettingsService settings, GlassStyle previous) {
        if (chromeTransparency != previous.chromeTransparency) settings.set(CHROME, Integer.toString(chromeTransparency));
        if (menuTransparency != previous.menuTransparency) settings.set(MENU, Integer.toString(menuTransparency));
        if (strength != previous.strength) settings.set(STRENGTH, Integer.toString(strength));
    }
}
