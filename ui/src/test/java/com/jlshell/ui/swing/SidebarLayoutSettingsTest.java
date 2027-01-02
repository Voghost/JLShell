package com.jlshell.ui.swing;

import com.jlshell.core.service.AppSettingsService;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.AccentColor;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.theme.ThemeService;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SidebarLayoutSettingsTest {
    @Test void settingsFromEarlierVersionsFallBackToInlineProtocol() {
        assertEquals(SidebarLayout.COMPACT, SidebarLayout.parse(null));
        assertEquals(SidebarLayout.COMPACT, SidebarLayout.parse(""));
        assertEquals(SidebarLayout.COMPACT, SidebarLayout.parse("unknown"));
        assertEquals(SidebarLayout.DETAIL, SidebarLayout.parse(" Detail "));
        assertEquals(SidebarLayout.GROUPED, SidebarLayout.parse("grouped"));
    }

    @Test void applyingAnActualChangePublishesAndRestoresItWithoutRewritingSortSettings() {
        var saved = new HashMap<String, String>();
        saved.put("ui.sidebar.sort", "modified-newest");
        var settings = new AppSettingsService() {
            public Optional<String> get(String key) { return Optional.ofNullable(saved.get(key)); }
            public void set(String key, String value) { saved.put(key, value); }
            public void remove(String key) { saved.remove(key); }
        };
        var registry = new ColorSchemeRegistry(null, null) {
            @Override public Optional<TerminalColorScheme> findByName(String name) { return Optional.empty(); }
        };
        try (var executor = Executors.newSingleThreadExecutor()) {
            var themes = new ThemeService(settings, registry, executor);
            var changes = new ArrayList<SidebarLayout>();
            try (var subscription = themes.onSidebarLayoutChanged(changes::add)) {
                themes.setSidebarLayout(SidebarLayout.DETAIL);
                themes.setSidebarLayout(SidebarLayout.DETAIL);
                themes.setSidebarLayout(SidebarLayout.GROUPED);
            }
            assertEquals(List.of(SidebarLayout.COMPACT, SidebarLayout.DETAIL, SidebarLayout.GROUPED), changes);
            assertEquals("modified-newest", saved.get("ui.sidebar.sort"));
            assertEquals("GROUPED", saved.get(SidebarLayout.SETTING));
            assertEquals(SidebarLayout.GROUPED, new ThemeService(settings, registry, executor).sidebarLayout());
        }
    }

    @Test void generalSettingsPreviewTracksTheDraftAndCanRevertToTheSavedLayout() throws Exception {
        var locale = Locale.getDefault();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
                var initial = new SwingSettingsGeneralPage.Values("zh_CN", "DARK", AccentColor.SKY,
                        null, 13, 10, 60, true, "stable", "https://example.test", SidebarLayout.GROUPED);
                var draft = new AtomicReference<SwingSettingsGeneralPage.Values>();
                var page = SwingSettingsGeneralPage.create(initial, List.of(), new I18nService(Locale.CHINA), null, draft::set);
                var picker = (JComboBox<?>) find(page, "settings-sidebar-layout");
                var preview = (JComponent) find(page, "settings.fontPreview");
                assertEquals(SidebarLayout.GROUPED, picker.getSelectedItem());
                int grouped = render(preview);
                picker.setSelectedItem(SidebarLayout.DETAIL);
                assertEquals(SidebarLayout.DETAIL, draft.get().sidebarLayout());
                int detail = render(preview);
                assertNotEquals(grouped, detail);
                picker.setSelectedItem(SidebarLayout.COMPACT);
                assertNotEquals(detail, render(preview));
                assertNotEquals(grouped, render(preview));
                picker.setSelectedItem(SidebarLayout.GROUPED);
                assertEquals(grouped, render(preview));
                assertEquals(initial, draft.get());
            });
        } finally { Locale.setDefault(locale); }
    }

    private static Component find(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container parent) for (var child : parent.getComponents()) {
            Component result = find(child, name);
            if (result != null) return result;
        }
        return null;
    }

    private static int render(JComponent preview) {
        preview.setSize(560, preview.getPreferredSize().height);
        var image = new BufferedImage(preview.getWidth(), preview.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try { preview.paint(g); }
        finally { g.dispose(); }
        return Arrays.hashCode(image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()));
    }
}
