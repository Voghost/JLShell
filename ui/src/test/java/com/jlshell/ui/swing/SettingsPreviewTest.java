package com.jlshell.ui.swing;

import com.jlshell.core.model.FontProfile;
import com.jlshell.core.service.AppSettingsService;
import com.jlshell.core.support.MutableValue;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.model.TerminalHighlightConfig;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.AccentColor;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.theme.ThemeService;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class SettingsPreviewTest {
    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void generalSettingsRemeasureExistingControlsAfterChangingFonts() throws Exception {
        Locale saved = Locale.getDefault();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
                var initial = new SwingSettingsGeneralPage.Values("zh_CN", "DARK", AccentColor.VIOLET,
                        "", 13, 30, 60, false, "beta", "");
                var page = SwingSettingsGeneralPage.create(initial, List.of(Font.MONOSPACED),
                        new I18nService(Locale.CHINA), null, ignored -> {});
                var picker = find(page, "settings-ui-font");
                var before = picker.getPreferredSize();
                try {
                    SwingTheme.install(AppTheme.LIGHT, "#3574f0", Font.MONOSPACED, 24);
                    SwingTheme.update(page);
                    assertEquals(Font.MONOSPACED, picker.getFont().getFamily());
                    assertTrue(picker.getPreferredSize().height >= picker.getFontMetrics(picker.getFont()).getHeight() + 12);
                    assertTrue(picker.getPreferredSize().width > before.width);
                } finally {
                    SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
                    SwingTheme.update(page);
                }
                assertEquals(before, picker.getPreferredSize());
            });
        } finally { Locale.setDefault(saved); }
    }

    @Test void generalPreviewUsesTheDraftWithoutChangingTheApplication() throws Exception {
        Locale saved = Locale.getDefault();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var i18n = new I18nService(Locale.CHINA);
                var initial = new SwingSettingsGeneralPage.Values("zh_CN", "DARK", AccentColor.VIOLET,
                        Font.SERIF, 13, 30, 60, false, "beta", "");
                JComponent page = SwingSettingsGeneralPage.create(initial, List.of(Font.SERIF, Font.MONOSPACED),
                        i18n, null, ignored -> {});
                var sample = (GeneralSettingsPreview) find(page, "settings.fontPreview");
                var applied = UIManager.getLookAndFeel();
                Font font = UIManager.getFont("defaultFont");
                int dark = render(sample);
                ((JComboBox<?>) find(page, "settings-theme")).setSelectedIndex(1);
                int light = render(sample);
                assertNotEquals(dark, light);
                ((JComboBox<?>) find(page, "settings-accent")).setSelectedItem(AccentColor.TEAL);
                int teal = render(sample);
                assertNotEquals(light, teal);
                ((JComboBox<?>) find(page, "settings-language")).setSelectedIndex(0);
                int english = render(sample);
                assertNotEquals(teal, english);
                ((JComboBox<?>) find(page, "settings-ui-font")).setSelectedItem(Font.MONOSPACED);
                int mono = render(sample);
                assertNotEquals(english, mono);
                ((JSpinner) find(page, "settings-size-8-24")).setValue(24);
                assertNotEquals(mono, render(sample));
                assertEquals(Locale.CHINA, i18n.getLocale());
                assertEquals(Locale.CHINA, Locale.getDefault());
                assertSame(applied, UIManager.getLookAndFeel());
                assertEquals(font, UIManager.getFont("defaultFont"));
            });
        } finally { Locale.setDefault(saved); }
    }

    @Test void paletteAndTypographyStayInSyncWithoutApplyingChanges() throws Exception {
        Locale saved = Locale.getDefault();
        try (var executor = Executors.newSingleThreadExecutor()) {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var settings = new AppSettingsService() {
                    public Optional<String> get(String key) { return Optional.empty(); }
                    public void set(String key, String value) { fail("Draft persisted " + key); }
                    public void remove(String key) { fail("Draft removed " + key); }
                };
                var registry = new ColorSchemeRegistry(null, null) {
                    public List<TerminalColorScheme> builtInSchemes() {
                        return List.of(TerminalColorScheme.dark(), TerminalColorScheme.light());
                    }
                    public List<TerminalColorScheme> customSchemes() { return List.of(); }
                };
                var themes = new ThemeService(settings, registry, executor);
                var applied = themes.activeColorScheme();
                var draft = new MutableValue<>(applied.withOpacity(.58));
                var initial = new SwingTerminalSettingsPage.Values(new FontProfile(Font.MONOSPACED, 13, false, 1),
                        5000, TerminalHighlightConfig.defaults());
                var changed = new java.util.concurrent.atomic.AtomicReference<SwingTerminalSettingsPage.Values>();
                try (var page = new SwingTerminalSettingsPage(initial, List.of(Font.MONOSPACED), List.of(Font.DIALOG),
                        registry.allSchemes(), new I18nService(Locale.CHINA), themes, draft, changed::set)) {
                    var font = (TerminalFontPreview) find(page, "settings-terminal-preview");
                    var colors = (TerminalFontPreview) find(page, "terminal.palettePreview");
                    int darkFont = render(font), darkColors = render(colors);
                    var selection = (JComboBox<?>) find(page, "settings-terminal-selection");
                    assertEquals("柔和高亮", selection.getSelectedItem());
                    selection.setSelectedItem("经典反色");
                    assertEquals(com.jlshell.terminal.model.TerminalSelectionStyle.INVERSE, changed.get().highlights().selectionStyle());
                    assertNotEquals(darkFont, render(font));
                    assertNotEquals(darkColors, render(colors));
                    selection.setSelectedIndex(0);
                    assertEquals(darkFont, render(font));
                    ((JList<?>) find(page, "terminal.colorSchemes")).setSelectedIndex(1);
                    int lightFont = render(font), lightColors = render(colors);
                    assertNotEquals(darkFont, lightFont);
                    assertNotEquals(darkColors, lightColors);
                    ((JSpinner) find(page, "settings-terminal-size")).setValue(32d);
                    ((JSpinner) find(page, "settings-terminal-spacing")).setValue(2d);
                    ((JCheckBox) find(page, "settings-terminal-ligatures")).doClick(0);
                    ((JComboBox<?>) find(page, "settings-terminal-chinese-font")).setSelectedItem(Font.DIALOG);
                    var expected = new FontProfile(Font.MONOSPACED, 32, true, 2, Font.DIALOG);
                    assertEquals(expected, font.getClientProperty("terminal.previewProfile"));
                    assertEquals(expected, colors.getClientProperty("terminal.previewProfile"));
                    assertNotEquals(lightFont, render(font));
                    assertNotEquals(lightColors, render(colors));
                    assertEquals(TerminalColorScheme.light().withOpacity(.58), draft.get());
                    assertEquals(applied, themes.activeColorScheme());
                }
            });
        } finally { Locale.setDefault(saved); }
    }

    private static Component find(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                Component result = find(child, name);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static int render(JComponent sample) {
        sample.setSize(340, sample.getPreferredSize().height);
        var image = new BufferedImage(sample.getWidth(), sample.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try { sample.paint(g); }
        finally { g.dispose(); }
        return Arrays.hashCode(image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()));
    }
}
