package com.jlshell.ui.swing;

import com.jlshell.core.model.FontProfile;
import com.jlshell.core.service.AppSettingsService;
import com.jlshell.core.support.MutableValue;
import com.jlshell.terminal.model.TerminalHighlightConfig;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.theme.GlassStyle;
import com.jlshell.ui.theme.ThemeService;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
@EnabledOnOs({OS.MAC, OS.WINDOWS})
class TerminalBackdropTest {
    @Test void acceptsDraftAndRemembersTransparencyWhileToggling() throws Exception {
        Locale saved = Locale.getDefault();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var original = TerminalColorScheme.dark();
                var draft = new MutableValue<>(original);
                var outer = new AtomicInteger(44);
                var panel = new TerminalGlassSettings(draft, new GlassStyle(outer.get(), 22, GlassStyle.STANDARD),
                        new I18nService(Locale.CHINA),
                        (opacity, style) -> { draft.set(draft.get().withOpacity(opacity)); outer.set(style.chromeTransparency()); });
                int defaultChrome = GlassStyle.DEFAULT.chromeTransparency();
                int defaultTerminal = ThemeService.DEFAULT_TERMINAL_TRANSPARENCY;
                double defaultOpacity = (100 - defaultTerminal) / 100d;
                var previews = new ArrayList<Integer>();
                panel.addPropertyChangeListener("glass.preview", event -> previews.add((Integer) event.getNewValue()));
                assertEquals(0, panel.previewTransparency());
                var toggle = (JCheckBox) find(panel, "terminal.glass.enabled");
                var slider = (JSlider) find(panel, "terminal.opacity");
                var chrome = (JSlider) find(panel, "terminal.glass.chrome");
                assertFalse(slider.isEnabled());
                assertFalse(chrome.isEnabled());
                toggle.doClick();
                assertTrue(slider.isEnabled());
                assertTrue(chrome.isEnabled());
                assertEquals(defaultOpacity, draft.get().opacity());
                assertEquals(44, outer.get());
                chrome.setValue(0);
                assertEquals(0, outer.get());
                assertEquals(defaultOpacity, draft.get().opacity());
                slider.setValue(95);
                assertEquals(.05, draft.get().opacity());
                assertEquals(0, outer.get());
                chrome.setValue(85);
                toggle.doClick();
                assertEquals(original, draft.get());
                assertFalse(chrome.isEnabled());
                toggle.doClick();
                assertEquals(.05, draft.get().opacity());
                assertEquals(85, outer.get());
                draft.set(TerminalColorScheme.light().withOpacity(.05));
                var reset = (JButton) find(panel, "terminal.glass.reset");
                reset.doClick();
                assertEquals(TerminalColorScheme.light().withOpacity(defaultOpacity), draft.get());
                assertEquals(defaultChrome, outer.get());
                assertEquals(defaultChrome, chrome.getValue());
                assertEquals(defaultTerminal, slider.getValue());
                chrome.setValue(40);
                reset.doClick();
                assertEquals(defaultChrome, chrome.getValue());
                assertEquals(defaultChrome, outer.get());
                assertEquals(List.of(44, 0, 85, 0, 85, defaultChrome, 40, defaultChrome), previews);
                var menu = (JSlider) find(panel, "terminal.glass.menu");
                var strong = (JToggleButton) find(panel, "terminal.glass.strong");
                menu.setValue(0);
                strong.doClick();
                assertEquals(new GlassStyle(defaultChrome, 0, GlassStyle.STRONG), panel.previewStyle());
                assertEquals(defaultOpacity, draft.get().opacity());
                toggle.doClick();
                assertFalse(menu.isEnabled());
                assertFalse(strong.isEnabled());
                toggle.doClick();
                assertEquals(new GlassStyle(defaultChrome, 0, GlassStyle.STRONG), panel.previewStyle());
                reset.doClick();
                assertEquals(GlassStyle.DEFAULT, panel.previewStyle());
                var popup = ((JComponent) find(panel, "terminal.glass.preview")).getComponentPopupMenu();
                assertTrue(((JRadioButtonMenuItem) popup.getComponent(GlassStyle.STANDARD)).isSelected());
                ((JRadioButtonMenuItem) popup.getComponent(GlassStyle.SOFT)).doClick(0);
                assertEquals(GlassStyle.SOFT, panel.previewStyle().strength());
                var previousColor = popup.getBackground();
                SwingTheme.install(AppTheme.LIGHT, "#8855ff", null, 13);
                SwingTheme.update(panel);
                assertNotEquals(previousColor, popup.getBackground());
                assertEquals(GlassStyle.SOFT, panel.previewStyle().strength());
                panel.close();
            });
        } finally { Locale.setDefault(saved); }
    }

    @Test void paletteAndFontChangesPreserveUnappliedGlassSettings() throws Exception {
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
                    public List<TerminalColorScheme> builtInSchemes() { return List.of(TerminalColorScheme.dark()); }
                    public List<TerminalColorScheme> customSchemes() {
                        return List.of(copyScheme(TerminalColorScheme.dark(), "legacy").withOpacity(.98));
                    }
                };
                var service = new ThemeService(settings, registry, executor);
                var draft = new MutableValue<>(service.activeColorScheme().withOpacity(.58));
                var initial = new SwingTerminalSettingsPage.Values(new FontProfile("Monospaced", 13, false, 1),
                        5000, TerminalHighlightConfig.defaults());
                try (var page = new SwingTerminalSettingsPage(initial, List.of("Monospaced"), List.of(),
                        registry.allSchemes(), new I18nService(Locale.CHINA), service, draft, ignored -> {})) {
                    assertNull(find(page, "terminal.glass.enabled"));
                    assertNull(find(page, "terminal.opacity"));
                    var list = (JList<?>) find(page, "terminal.colorSchemes");
                    list.setSelectedIndex(1);
                    assertEquals("legacy", draft.get().name());
                    assertEquals(.58, draft.get().opacity());
                    draft.set(draft.get().withOpacity(.36));
                    ((JSpinner) find(page, "settings-terminal-size")).setValue(14d);
                    list.setSelectedIndex(0);
                    assertEquals(TerminalColorScheme.dark().withOpacity(.36), draft.get());
                    assertEquals(ThemeService.DEFAULT_TERMINAL_OPACITY, service.activeColorScheme().opacity());
                }
            });
        } finally { Locale.setDefault(saved); }
    }

    @Test void nativeBackdropCanBeRemovedAfterRenamingTheWindow() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(WindowsFrameMode.useSolidFrame(), "Solid compatibility frame");
        var frame = new AtomicReference<JFrame>();
        var ready = new CompletableFuture<Void>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var window = new JFrame("Glass test");
                frame.set(window);
                var backdrop = new TerminalBackdrop(window);
                backdrop.prepare(true);
                window.setSize(360, 200);
                window.getRootPane().addPropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, event -> {
                    if (Boolean.TRUE.equals(event.getNewValue())) {
                        window.setTitle("Session test");
                        SwingUtilities.invokeLater(() -> backdrop.update(TerminalColorScheme.dark()));
                    } else if (Boolean.TRUE.equals(event.getOldValue())) ready.complete(null);
                    else ready.completeExceptionally(new AssertionError("Backdrop unavailable"));
                });
                window.setVisible(true);
                backdrop.update(TerminalColorScheme.dark().withOpacity(.65));
            });
            ready.get(10, TimeUnit.SECONDS);
        } finally { SwingUtilities.invokeAndWait(() -> { if (frame.get() != null) frame.get().dispose(); }); }
    }

    @Test void dialogRestoresMaterialAfterBeingHiddenAndRespectsDisabling() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(WindowsFrameMode.useSolidFrame(), "Solid compatibility frame");
        var dialog = new AtomicReference<JDialog>();
        var effect = new AtomicReference<TerminalBackdrop>();
        var shown = new CompletableFuture<Void>();
        var restored = new CompletableFuture<Void>();
        String key = RefreshableTerminalPanel.BACKDROP_ACTIVE;
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var window = new JDialog((java.awt.Frame) null, "JLShell backdrop lifecycle test");
                dialog.set(window);
                var backdrop = new TerminalBackdrop(window);
                effect.set(backdrop);
                backdrop.prepare(true);
                window.setSize(340, 190);
                window.getRootPane().addPropertyChangeListener(key, event -> {
                    if (Boolean.TRUE.equals(event.getNewValue())) {
                        if (!shown.complete(null)) restored.complete(null);
                    }
                });
                window.setVisible(true);
                backdrop.update(true, false);
            });
            shown.get(8, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> {
                var window = dialog.get();
                window.setVisible(false);
                window.getRootPane().putClientProperty(key, false);
                window.setVisible(true);
            });
            restored.get(8, TimeUnit.SECONDS);
            var settled = new CompletableFuture<Void>();
            SwingUtilities.invokeAndWait(() -> {
                var window = dialog.get();
                window.setVisible(false);
                window.setVisible(true);
                effect.get().update(false, false);
                var afterRestore = new Timer(350, event -> settled.complete(null));
                afterRestore.setRepeats(false);
                afterRestore.start();
            });
            settled.get(5, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> assertEquals(false, dialog.get().getRootPane().getClientProperty(key)));
        } finally {
            SwingUtilities.invokeAndWait(() -> { if (dialog.get() != null) dialog.get().dispose(); });
        }
    }

    @Test void previewDialogFollowsHostWithoutChangingEditorBackground() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(WindowsFrameMode.useSolidFrame(), "Solid compatibility frame");
        var owner = new AtomicReference<JFrame>();
        var ready = new CompletableFuture<Void>();
        var closed = new CompletableFuture<Void>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var host = new JFrame("JLShell preview host");
                owner.set(host);
                var root = host.getRootPane();
                WorkbenchGlass.setTransparency(root, 24);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                host.setSize(360, 220);
                host.setVisible(true);
                var preview = new JDialog(host, "JLShell preview test");
                var content = new JPanel();
                var editor = new JTextArea("Test");
                content.add(editor);
                preview.add(content);
                SwingDialogChrome.configurePreview(preview);
                preview.getRootPane().addPropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, event -> {
                    if (Boolean.TRUE.equals(event.getNewValue())) ready.complete(null);
                });
                preview.addWindowListener(new java.awt.event.WindowAdapter() {
                    @Override public void windowClosed(java.awt.event.WindowEvent event) { closed.complete(null); }
                });
                preview.setSize(320, 160);
                preview.setVisible(true);
                ready.thenRunAsync(() -> {
                    try {
                        assertEquals(24, WorkbenchGlass.transparency(content));
                        assertFalse(content.isOpaque());
                        assertTrue(editor.isOpaque());
                        WorkbenchGlass.setTransparency(root, 62);
                        assertEquals(62, WorkbenchGlass.transparency(content));
                        WorkbenchGlass.setTransparency(root, 0);
                        assertTrue(content.isOpaque());
                    } catch (Throwable error) {
                        closed.completeExceptionally(error);
                    } finally { preview.dispose(); }
                }, SwingUtilities::invokeLater);
            });
            closed.get(8, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> assertEquals(0,
                    owner.get().getRootPane().getPropertyChangeListeners(WorkbenchGlass.STYLE).length));
        } finally {
            SwingUtilities.invokeAndWait(() -> { if (owner.get() != null) owner.get().dispose(); });
        }
    }

    private static Component find(Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof Container parent) for (Component child : parent.getComponents()) {
            var match = find(child, name);
            if (match != null) return match;
        }
        return null;
    }
}
