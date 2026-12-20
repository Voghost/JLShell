package com.jlshell.terminal.support;

import java.awt.Color;
import java.awt.Font;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.DoubleSupplier;

import com.jediterm.terminal.HyperlinkStyle;
import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.emulator.ColorPalette;
import com.jediterm.terminal.ui.TerminalActionPresentation;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;
import com.jlshell.core.model.FontProfile;
import com.jlshell.core.shortcut.ShortcutConverter;
import com.jlshell.core.shortcut.ShortcutRegistry;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.model.TerminalRuntimeSettings;
import com.jlshell.terminal.model.TerminalSelectionStyle;
import javax.swing.KeyStroke;

/**
 * 可变终端设置提供器。
 * 后续字体或主题切换时，不必重建整个 SSH 会话。
 */
public class JlshellSettingsProvider extends DefaultSettingsProvider {

    private final AtomicReference<TerminalFont> font;
    private final DoubleSupplier defaultFontSize;
    private final AtomicReference<TerminalColorScheme> colorScheme;
    private final AtomicReference<ColorPalette> colorPalette;
    private volatile Color backdropTint;
    private final TerminalColor defaultForeground;
    private final TerminalColor defaultBackground;
    private final AtomicReference<TerminalRuntimeSettings> runtimeSettings;
    private final ShortcutRegistry shortcutRegistry;
    private com.jlshell.terminal.service.TerminalHighlightService highlights;
    public void setHighlights(com.jlshell.terminal.service.TerminalHighlightService highlights) { this.highlights = highlights; }
    public com.jlshell.terminal.service.TerminalHighlightService highlights() { return highlights; }


    // 可变的 KeyStroke 列表引用，用于 refreshActions() 时原地更新
    private final List<KeyStroke> copyStrokes;
    private final List<KeyStroke> pasteStrokes;
    private final List<KeyStroke> clearBufferStrokes;
    private final List<KeyStroke> findStrokes;
    private final List<KeyStroke> selectAllStrokes;
    private final List<KeyStroke> pageUpStrokes;
    private final List<KeyStroke> pageDownStrokes;
    private final List<KeyStroke> lineUpStrokes;
    private final List<KeyStroke> lineDownStrokes;

    public JlshellSettingsProvider(FontProfile fontProfile, TerminalColorScheme colorScheme) {
        this(fontProfile, colorScheme, TerminalRuntimeSettings.defaults(), null);
    }

    public JlshellSettingsProvider(FontProfile fontProfile, TerminalColorScheme colorScheme,
                                   TerminalRuntimeSettings runtimeSettings) {
        this(fontProfile, colorScheme, runtimeSettings, null);
    }

    public JlshellSettingsProvider(FontProfile fontProfile, TerminalColorScheme colorScheme,
                                   TerminalRuntimeSettings runtimeSettings,
                                   ShortcutRegistry shortcutRegistry) {
        this(fontProfile, colorScheme, runtimeSettings, shortcutRegistry, null);
    }

    public JlshellSettingsProvider(FontProfile fontProfile, TerminalColorScheme colorScheme,
                                   TerminalRuntimeSettings runtimeSettings, ShortcutRegistry shortcutRegistry,
                                   DoubleSupplier defaultFontSize) {
        this.font = new AtomicReference<>(new TerminalFont(fontProfile, fontProfile));
        this.defaultFontSize = defaultFontSize;
        this.colorScheme = new AtomicReference<>(colorScheme);
        this.colorPalette = new AtomicReference<>(buildPalette(colorScheme));
        this.backdropTint = backdropTint(colorScheme);
        this.defaultForeground = new ThemeColor(() -> this.colorScheme.get().foreground());
        this.defaultBackground = new ThemeColor(() -> this.colorScheme.get().background());
        this.runtimeSettings = new AtomicReference<>(
                runtimeSettings == null ? TerminalRuntimeSettings.defaults() : runtimeSettings);
        this.shortcutRegistry = shortcutRegistry;

        // 初始化可变 KeyStroke 列表
        this.copyStrokes = buildKeyStrokes("terminal.copy");
        this.pasteStrokes = buildKeyStrokes("terminal.paste");
        this.clearBufferStrokes = buildKeyStrokes("terminal.clearBuffer");
        this.findStrokes = buildKeyStrokes("terminal.find");
        this.selectAllStrokes = buildKeyStrokes("terminal.selectAll");
        this.pageUpStrokes = buildKeyStrokes("terminal.pageUp");
        this.pageDownStrokes = buildKeyStrokes("terminal.pageDown");
        this.lineUpStrokes = buildKeyStrokes("terminal.lineUp");
        this.lineDownStrokes = buildKeyStrokes("terminal.lineDown");
    }

    /**
     * 从 ShortcutRegistry 刷新所有终端快捷键的 KeyStroke 列表。
     * 因为 TerminalActionPresentation 存储的是列表引用，原地修改即可生效。
     */
    public void refreshActions() {
        if (shortcutRegistry == null) return;
        refreshKeyStrokes(copyStrokes, "terminal.copy");
        refreshKeyStrokes(pasteStrokes, "terminal.paste");
        refreshKeyStrokes(clearBufferStrokes, "terminal.clearBuffer");
        refreshKeyStrokes(findStrokes, "terminal.find");
        refreshKeyStrokes(selectAllStrokes, "terminal.selectAll");
        refreshKeyStrokes(pageUpStrokes, "terminal.pageUp");
        refreshKeyStrokes(pageDownStrokes, "terminal.pageDown");
        refreshKeyStrokes(lineUpStrokes, "terminal.lineUp");
        refreshKeyStrokes(lineDownStrokes, "terminal.lineDown");
    }

    private List<KeyStroke> buildKeyStrokes(String id) {
        List<KeyStroke> strokes = new ArrayList<>();
        if (shortcutRegistry != null) {
            String primary = shortcutRegistry.getEffectivePrimary(id);
            String secondary = shortcutRegistry.getEffectiveSecondary(id);
            if (primary != null) strokes.add(ShortcutConverter.toKeyStroke(primary));
            if (secondary != null) strokes.add(ShortcutConverter.toKeyStroke(secondary));
        }
        return strokes;
    }

    private void refreshKeyStrokes(List<KeyStroke> target, String id) {
        target.clear();
        String primary = shortcutRegistry.getEffectivePrimary(id);
        String secondary = shortcutRegistry.getEffectiveSecondary(id);
        if (primary != null) target.add(ShortcutConverter.toKeyStroke(primary));
        if (secondary != null) target.add(ShortcutConverter.toKeyStroke(secondary));
    }

    // ── 快捷键覆写 ──

    @Override
    public TerminalActionPresentation getCopyActionPresentation() {
        if (shortcutRegistry == null) return super.getCopyActionPresentation();
        return new TerminalActionPresentation("Copy", copyStrokes);
    }

    @Override
    public TerminalActionPresentation getPasteActionPresentation() {
        if (shortcutRegistry == null) {
            // 保留原有 Shift+Insert 逻辑
            List<KeyStroke> strokes = new ArrayList<>(super.getPasteActionPresentation().getKeyStrokes());
            strokes.add(KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, InputEvent.SHIFT_DOWN_MASK));
            return new TerminalActionPresentation("Paste", strokes);
        }
        return new TerminalActionPresentation("Paste", pasteStrokes);
    }

    @Override
    public TerminalActionPresentation getClearBufferActionPresentation() {
        if (shortcutRegistry == null) return super.getClearBufferActionPresentation();
        return new TerminalActionPresentation("Clear Buffer", clearBufferStrokes);
    }

    @Override
    public TerminalActionPresentation getFindActionPresentation() {
        if (shortcutRegistry == null) return super.getFindActionPresentation();
        return new TerminalActionPresentation("Find", findStrokes);
    }

    @Override
    public TerminalActionPresentation getSelectAllActionPresentation() {
        if (shortcutRegistry == null) return super.getSelectAllActionPresentation();
        return new TerminalActionPresentation("Select All", selectAllStrokes);
    }

    @Override
    public TerminalActionPresentation getPageUpActionPresentation() {
        if (shortcutRegistry == null) return super.getPageUpActionPresentation();
        return new TerminalActionPresentation("Page Up", pageUpStrokes);
    }

    @Override
    public TerminalActionPresentation getPageDownActionPresentation() {
        if (shortcutRegistry == null) return super.getPageDownActionPresentation();
        return new TerminalActionPresentation("Page Down", pageDownStrokes);
    }

    @Override
    public TerminalActionPresentation getLineUpActionPresentation() {
        if (shortcutRegistry == null) return super.getLineUpActionPresentation();
        return new TerminalActionPresentation("Line Up", lineUpStrokes);
    }

    @Override
    public TerminalActionPresentation getLineDownActionPresentation() {
        if (shortcutRegistry == null) return super.getLineDownActionPresentation();
        return new TerminalActionPresentation("Line Down", lineDownStrokes);
    }

    // ── 以下为原有方法，保持不变 ──

    public void updateFontProfile(FontProfile updatedFontProfile) {
        font.updateAndGet(previous -> new TerminalFont(updatedFontProfile, previous.configured() == previous.effective()
                ? updatedFontProfile : atSize(updatedFontProfile, previous.effective().size())));
        synchronized (fallbackFonts) { fallbackFonts.clear(); }
    }

    void zoomFont(int steps) {
        font.updateAndGet(previous -> new TerminalFont(previous.configured(),
                atSize(previous.configured(), Math.clamp(previous.effective().size() + steps, 8, 32))));
    }

    void resetFontSize() {
        font.updateAndGet(previous -> {
            FontProfile configured = previous.configured();
            if (defaultFontSize != null) configured = atSize(configured, defaultFontSize.getAsDouble());
            return new TerminalFont(configured, configured);
        });
    }

    private static FontProfile atSize(FontProfile profile, double size) {
        return profile.size() == size ? profile : new FontProfile(profile.family(), size,
                profile.ligaturesEnabled(), profile.lineSpacing(), profile.chineseFamily());
    }

    private record TerminalFont(FontProfile configured, FontProfile effective) {}

    public void updateColorScheme(TerminalColorScheme updatedColorScheme) {
        colorScheme.set(updatedColorScheme);
        colorPalette.set(buildPalette(updatedColorScheme));
        backdropTint = backdropTint(updatedColorScheme);
    }

    // 在配色变化时计算一次，避免滚动期间重复做亮度换算及创建颜色对象。
    private static Color backdropTint(TerminalColorScheme scheme) {
        return scheme.opacity() >= 1 ? null : scheme.glassTint();
    }

    Color backdropTint() {
        return backdropTint;
    }

    public Color backgroundColor() {
        return colorScheme.get().background();
    }

    public Color foregroundColor() {
        return colorScheme.get().foreground();
    }

    public double opacity() {
        return colorScheme.get().opacity();
    }

    public TextStyle defaultTextStyle() {
        return new TextStyle(defaultForeground, defaultBackground);
    }

    @Override
    public com.jediterm.terminal.TerminalColor getDefaultBackground() {
        return defaultBackground;
    }

    @Override
    public com.jediterm.terminal.TerminalColor getDefaultForeground() {
        return defaultForeground;
    }

    /** Keep default colors live in existing screen/history cells; explicit remote RGB stays literal. */
    private static final class ThemeColor extends TerminalColor {
        ThemeColor(java.util.function.Supplier<Color> color) {
            super(() -> {
                Color value = color.get();
                return new com.jediterm.core.Color(value.getRed(), value.getGreen(), value.getBlue());
            });
        }
        // JediTerm's supplier constructor ignores the supplier in equals/hashCode. Distinguish
        // foreground from background so style merging and inverse text retain their semantics.
        @Override public boolean equals(Object other) { return this == other; }
        @Override public int hashCode() { return System.identityHashCode(this); }
    }

    @Override
    public ColorPalette getTerminalColorPalette() {
        return colorPalette.get();
    }

    @Override
    public Font getTerminalFont() {
        FontProfile profile = font.get().effective();
        return new Font(profile.family(), Font.PLAIN, Math.max(1, (int) Math.round(profile.size())));
    }

    public Font getTerminalFontFor(int codePoint, int style) {
        var key = new FallbackFontKey(font.get().effective(), codePoint, style);
        synchronized (fallbackFonts) {
            return fallbackFonts.computeIfAbsent(key,
                    value -> TerminalFontResolver.resolve(value.profile(), value.codePoint(), value.style()));
        }
    }

    private record FallbackFontKey(FontProfile profile, int codePoint, int style) {}
    private final java.util.Map<FallbackFontKey, Font> fallbackFonts = new java.util.LinkedHashMap<>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<FallbackFontKey, Font> eldest) {
            return size() > 512;
        }
    };

    @Override
    public float getTerminalFontSize() {
        return (float) font.get().effective().size();
    }

    @Override
    public float getLineSpacing() {
        return (float) font.get().effective().lineSpacing();
    }

    private TerminalSelectionStyle selectionStyle() {
        return highlights == null ? TerminalSelectionStyle.SOFT : highlights.config().selectionStyle();
    }

    @Override
    public boolean useInverseSelectionColor() {
        return selectionStyle() == TerminalSelectionStyle.INVERSE;
    }

    private record SelectionPalette(TerminalColorScheme scheme, TerminalSelectionStyle style,
                                    TerminalSelectionStyle.Colors colors) {}
    private volatile SelectionPalette cachedSelection;

    private TerminalSelectionStyle.Colors selectionColors() {
        var scheme = colorScheme.get();
        var style = selectionStyle();
        var cached = cachedSelection;
        if (cached == null || cached.scheme() != scheme || cached.style() != style) {
            cachedSelection = cached = new SelectionPalette(scheme, style, style.colors(scheme));
        }
        return cached.colors();
    }

    @Override
    public TextStyle getSelectionColor() {
        // JediTerm caches the TextStyle, so resolve its colors against the current draft-free settings.
        return new TextStyle(new ThemeColor(() -> selectionColors().foreground()),
                new ThemeColor(() -> selectionColors().background()));
    }

    @Override
    public TextStyle getFoundPatternColor() {
        TerminalColorScheme scheme = colorScheme.get();
        return new TextStyle(toTerminalColor(scheme.searchMatchForeground()), toTerminalColor(scheme.searchMatchBackground()));
    }

    @Override
    public TextStyle getHyperlinkColor() {
        TerminalColor foreground = toTerminalColor(colorScheme.get().hyperlinkColor());
        return new TextStyle(foreground, null);
    }

    @Override
    public HyperlinkStyle.HighlightMode getHyperlinkHighlightingMode() {
        return HyperlinkStyle.HighlightMode.HOVER;
    }

    @Override
    public boolean altSendsEscape() {
        return true;
    }

    @Override
    public boolean DECCompatibilityMode() {
        return true;
    }

    @Override
    public boolean useAntialiasing() {
        return true;
    }

    @Override
    public int maxRefreshRate() {
        return 60;
    }

    @Override
    public int getBufferMaxLinesCount() {
        return runtimeSettings.get().scrollbackLines();
    }

    @Override
    public boolean audibleBell() {
        return false;
    }

    @Override
    public boolean copyOnSelect() {
        return false;
    }

    @Override
    public boolean pasteOnMiddleMouseClick() {
        return false;
    }

    @Override
    public boolean scrollToBottomOnTyping() {
        return true;
    }

    @Override
    public boolean enableMouseReporting() {
        return true;
    }

    private TerminalColor toTerminalColor(Color color) {
        return TerminalColor.rgb(color.getRed(), color.getGreen(), color.getBlue());
    }

    private static ColorPalette buildPalette(TerminalColorScheme scheme) {
        java.awt.Color[] ansi = scheme.ansiColors();
        com.jediterm.core.Color[] jediColors = new com.jediterm.core.Color[16];
        for (int i = 0; i < 16; i++) {
            jediColors[i] = new com.jediterm.core.Color(ansi[i].getRed(), ansi[i].getGreen(), ansi[i].getBlue());
        }
        return new ColorPalette() {
            @Override
            protected com.jediterm.core.Color getForegroundByColorIndex(int colorIndex) {
                return jediColors[colorIndex];
            }

            @Override
            protected com.jediterm.core.Color getBackgroundByColorIndex(int colorIndex) {
                return jediColors[colorIndex];
            }
        };
    }
}
