package com.jlshell.ui.theme;

import com.jlshell.core.service.AppSettingsService;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import com.jlshell.ui.support.UiThread;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class TerminalThemeFollowingTest {
    @BeforeAll static void toolkit() throws Exception {
    }

    @Test void glassPresetsFollowThePlatform() {
        assertEquals(new GlassStyle(16, 12, GlassStyle.STANDARD), GlassStyle.defaultStyle(true));
        assertEquals(15, ThemeService.defaultTerminalTransparency(true));
        assertEquals(new GlassStyle(24, 22, GlassStyle.STANDARD), GlassStyle.defaultStyle(false));
        assertEquals(27, ThemeService.defaultTerminalTransparency(false));
    }

    @Test void windowsStartsOpaqueUnlessGlassIsConfigured() {
        assertEquals(1d, ThemeService.initialOpacity(true));
        assertEquals(.73, ThemeService.initialOpacity(false));
    }

    @Test void restoresOpacityBeforeAndAfterResolvingTheScheme() throws Exception {
        Map<String, String> values = new HashMap<>();
        var settings = new AppSettingsService() {
            public Optional<String> get(String key) { return Optional.ofNullable(values.get(key)); }
            public void set(String key, String value) { values.put(key, value); }
            public void remove(String key) { values.remove(key); }
        };
        var registry = new ColorSchemeRegistry(null, null) {
            public Optional<TerminalColorScheme> findByName(String name) {
                return Optional.of(copyScheme(TerminalColorScheme.dark(), name));
            }
        };
        try (var executor = Executors.newSingleThreadExecutor()) {
            var service = UiThread.supplyAsync(() -> {
                var first = new ThemeService(settings, registry, executor);
                assertEquals(ThemeService.DEFAULT_TERMINAL_OPACITY, first.activeColorScheme().opacity());
                var chrome = new ArrayList<Integer>();
                var subscription = first.onGlassStyleChanged(style -> chrome.add(style.chromeTransparency()));
                assertEquals(GlassStyle.DEFAULT, first.glassStyle());
                first.setGlassStyle(new GlassStyle(85, 56, GlassStyle.STRONG));
                first.setActiveColorScheme(TerminalColorScheme.dark().withOpacity(.05));
                first.setTheme(AppTheme.LIGHT);
                assertEquals(.05, first.activeColorScheme().opacity());
                assertEquals(new GlassStyle(85, 56, GlassStyle.STRONG), first.glassStyle());
                first.setTheme(AppTheme.DARK);
                first.setGlassStyle(new GlassStyle(0, 0, GlassStyle.STRONG));
                subscription.close();
                assertEquals(List.of(GlassStyle.DEFAULT.chromeTransparency(), 85, 0), chrome);
                var restored = new ThemeService(settings, registry, executor);
                assertEquals(.05, restored.activeColorScheme().opacity());
                assertEquals(new GlassStyle(0, 0, GlassStyle.STRONG), restored.glassStyle());
                return restored;
            }).get(10, TimeUnit.SECONDS);
            executor.submit(() -> {}).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> {
                assertEquals(.05, service.activeColorScheme().opacity());
                assertEquals(new GlassStyle(0, 0, GlassStyle.STRONG), service.glassStyle());
                values.put("terminal.background.opacity", "NaN");
                values.put("ui.chrome.transparency", "invalid");
                values.put("ui.menu.transparency", "-1");
                values.put("ui.glass.strength", "3");
                var fallback = new ThemeService(settings, registry, executor);
                assertEquals(ThemeService.DEFAULT_TERMINAL_OPACITY, fallback.activeColorScheme().opacity());
                assertEquals(GlassStyle.DEFAULT, fallback.glassStyle());
                values.put("terminal.background.opacity", "1");
                var disabled = new ThemeService(settings, registry, executor);
                assertEquals(1, disabled.activeColorScheme().opacity());
                return null;
            }).get(10, TimeUnit.SECONDS);
        }
    }

    @Test void remembersBothKindsAndIgnoresStaleStartupResult() throws Exception {
        Map<String, String> values = new HashMap<>();
        var settings = new AppSettingsService() {
            public Optional<String> get(String key) { return Optional.ofNullable(values.get(key)); }
            public void set(String key, String value) { values.put(key, value); }
            public void remove(String key) { values.remove(key); }
        };
        var registry = new ColorSchemeRegistry(null, null) {
            public Optional<TerminalColorScheme> findByName(String name) {
                return Optional.of(copyScheme(name.equals("custom-light") ? TerminalColorScheme.light() : TerminalColorScheme.dark(), name));
            }
        };
        var startup = new AtomicReference<Runnable>();
        var executor = new AbstractExecutorService() {
            public void execute(Runnable task) { startup.set(task); }
            public void shutdown() {}
            public List<Runnable> shutdownNow() { return List.of(); }
            public boolean isShutdown() { return false; }
            public boolean isTerminated() { return false; }
            public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
        };
        var service = UiThread.supplyAsync(() -> {
            var theme = new ThemeService(settings, registry, executor);
            theme.setActiveColorScheme(registry.copyScheme(TerminalColorScheme.dark(), "custom-dark"));
            theme.setTheme(AppTheme.LIGHT);
            assertTrue(theme.activeColorScheme().isLight());
            theme.setActiveColorScheme(registry.copyScheme(TerminalColorScheme.light(), "custom-light"));
            theme.setTheme(AppTheme.DARK);
            assertEquals("custom-dark", theme.activeColorScheme().name());
            theme.setTheme(AppTheme.LIGHT);
            assertEquals("custom-light", theme.activeColorScheme().name());
            return theme;
        }).get(10, TimeUnit.SECONDS);
        startup.get().run();
        UiThread.supplyAsync(() -> {
            assertEquals("custom-light", service.activeColorScheme().name());
            assertEquals("custom-light", values.get("terminal.colorScheme.active"));
            assertEquals("custom-dark", values.get("terminal.colorScheme.DARK"));
            return null;
        }).get(10, TimeUnit.SECONDS);
    }
}
