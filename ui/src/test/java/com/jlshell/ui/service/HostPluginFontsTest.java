package com.jlshell.ui.service;

import com.jlshell.core.model.FontProfile;
import com.jlshell.core.service.AppSettingsService;
import com.jlshell.core.service.impl.PersistentFontProfileService;
import com.jlshell.plugin.api.ui.FontSpec;
import com.jlshell.plugin.loader.ScopedPluginFonts;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import com.jlshell.ui.support.BundledFontLoader;
import com.jlshell.ui.support.UiThread;
import com.jlshell.ui.theme.ThemeService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.awt.EventQueue;
import java.awt.Font;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class HostPluginFontsTest {
    @Test void reflectsPersistedPreferencesAndPublishesInitialDistinctOrderedChanges() throws Exception {
        var settings = new Settings();
        var profiles = new PersistentFontProfileService(settings);
        var executor = Executors.newSingleThreadExecutor();
        var themes = UiThread.supplyAsync(() -> new ThemeService(settings, new ColorSchemeRegistry(null, null), executor))
                .get(10, TimeUnit.SECONDS);
        var fonts = new HostPluginFonts(profiles, themes);
        List<FontSpec> terminal = new CopyOnWriteArrayList<>(), ui = new CopyOnWriteArrayList<>();
        var registered = new CompletableFuture<Boolean>();
        var first = fonts.onTerminalFontChanged(spec -> {
            terminal.add(spec);
            registered.complete(!Font.DIALOG.equals(new Font(spec.family(), Font.PLAIN, 13).getFamily(Locale.ROOT))
                    || !Font.DIALOG.equals(new Font(BundledFontLoader.BUNDLED_FONT_FAMILY, Font.PLAIN, 13).getFamily(Locale.ROOT)));
        });
        var second = fonts.onUiFontChanged(ui::add);
        assertTrue(registered.get(10, TimeUnit.SECONDS), "Bundled font must be usable before the first notification");
        drain();
        assertEquals(List.of(new FontSpec("SauceCodePro NFM", 13)), terminal);
        assertEquals(List.of(new FontSpec("", 13)), ui);
        profiles.updateActiveProfile(new FontProfile("Example Mono", 15.5, true, 1));
        profiles.updateActiveProfile(new FontProfile("Example Mono", 15.5, false, 2)); // Same visible font.
        profiles.updateActiveProfile(new FontProfile("Second Mono", 17, false, 2));
        UiThread.supplyAsync(() -> {
            settings.set("ui.font.family", "Example UI"); settings.set("ui.font.size", "16");
            themes.refreshUiFont(); themes.refreshUiFont(); return null;
        }).get(10, TimeUnit.SECONDS);
        drain();
        assertEquals(List.of(new FontSpec("SauceCodePro NFM", 13), new FontSpec("Example Mono", 15.5), new FontSpec("Second Mono", 17)), terminal);
        assertEquals(List.of(new FontSpec("", 13), new FontSpec("Example UI", 16)), ui);
        assertEquals(new FontSpec("Second Mono", 17), fonts.terminalFont());
        assertEquals(new FontSpec("Example UI", 16), fonts.uiFont());
        assertEquals(16, themes.uiFont().size());
        int reads = settings.reads;
        fonts.terminalFont(); fonts.uiFont(); assertEquals(reads, settings.reads, "Snapshot getters must not access storage");
        first.close(); second.close(); fonts.close(); executor.shutdownNow(); drain();
    }

    @Test void bundledFontLoadsOnceOffEdtAndPendingEventsKeepOrderAndCancellation() throws Exception {
        var settings = new Settings();
        var profiles = new PersistentFontProfileService(settings);
        var executor = Executors.newSingleThreadExecutor();
        var themes = UiThread.supplyAsync(() -> new ThemeService(settings, new ColorSchemeRegistry(null, null), executor))
                .get(10, TimeUnit.SECONDS);
        var loads = new AtomicInteger();
        var started = new CompletableFuture<Boolean>();
        var release = new CompletableFuture<Void>();
        try (var fonts = new HostPluginFonts(profiles, themes, () -> {
            loads.incrementAndGet();
            started.complete(EventQueue.isDispatchThread());
            release.join();
        })) {
            fonts.terminalFont();
            fonts.onUiFontChanged(ignored -> {});
            profiles.updateActiveProfile(new FontProfile("Example Mono", 17, true, 1));
            drain();
            assertEquals(0, loads.get());
            List<String> received = new CopyOnWriteArrayList<>();
            var done = new CompletableFuture<Boolean>();
            fonts.onTerminalFontChanged(font -> {
                received.add(font.family());
                if ("Last".equals(font.family())) done.complete(EventQueue.isDispatchThread());
            });
            drain();
            assertEquals(List.of("Example Mono"), received);
            assertEquals(0, loads.get());
            profiles.updateActiveProfile(new FontProfile(BundledFontLoader.BUNDLED_FONT_FAMILY, 14, true, 1));
            assertFalse(started.get(10, TimeUnit.SECONDS));
            var cancelled = fonts.onTerminalFontChanged(font -> received.add("cancelled"));
            profiles.updateActiveProfile(new FontProfile("Last", 15, true, 1));
            drain();
            cancelled.close();
            assertEquals(List.of("Example Mono"), received);
            release.complete(null);
            assertTrue(done.get(10, TimeUnit.SECONDS));
            drain();
            assertEquals(List.of("Example Mono", BundledFontLoader.BUNDLED_FONT_FAMILY, "Last"), received);
            assertEquals(1, loads.get());
        } finally {
            release.complete(null);
            executor.shutdownNow();
        }
    }

    @Test void rapidUpdatesBeforeInitialDeliveryNeverRevertTheCurrentFont() throws Exception {
        var settings = new Settings(); var profiles = new PersistentFontProfileService(settings);
        var executor = Executors.newSingleThreadExecutor();
        var themes = UiThread.supplyAsync(() -> new ThemeService(settings, new ColorSchemeRegistry(null, null), executor))
                .get(10, TimeUnit.SECONDS);
        var fonts = new HostPluginFonts(profiles, themes);
        List<FontSpec> received = new CopyOnWriteArrayList<>();
        com.jlshell.terminal.support.SwingExecutors.supplyOnEdtAsync(() -> {
            fonts.onTerminalFontChanged(received::add);
            profiles.updateActiveProfile(new FontProfile("First", 16, true, 1));
            profiles.updateActiveProfile(new FontProfile("Latest", 18, true, 1));
            assertEquals(new FontSpec("Latest", 18), fonts.terminalFont());
            assertTrue(received.isEmpty(), "Callbacks must not execute inside the preference write");
            return null;
        }).get(10, TimeUnit.SECONDS);
        drain();
        assertEquals(List.of(new FontSpec("Latest", 18)), received);
        fonts.close(); executor.shutdownNow(); drain();
    }

    @Test void pendingInitialDeliveryIsCancelledAndFailingSubscriberCannotBreakOthers() throws Exception {
        var settings = new Settings(); var profiles = new PersistentFontProfileService(settings);
        var executor = Executors.newSingleThreadExecutor();
        var themes = UiThread.supplyAsync(() -> new ThemeService(settings, new ColorSchemeRegistry(null, null), executor))
                .get(10, TimeUnit.SECONDS);
        var fonts = new HostPluginFonts(profiles, themes);
        var scoped = new ScopedPluginFonts(fonts);
        List<FontSpec> received = new CopyOnWriteArrayList<>();
        com.jlshell.terminal.support.SwingExecutors.supplyOnEdtAsync(() -> {
            scoped.onUiFontChanged(received::add); scoped.close(); return null;
        }).get(10, TimeUnit.SECONDS);
        drain(); assertTrue(received.isEmpty());
        fonts.onTerminalFontChanged(font -> { throw new IllegalStateException("test subscriber failure"); });
        var initial = new CountDownLatch(1);
        fonts.onTerminalFontChanged(font -> { received.add(font); initial.countDown(); });
        assertTrue(initial.await(10, TimeUnit.SECONDS));
        profiles.updateActiveProfile(new FontProfile("Next", 19, true, 1)); drain();
        assertEquals(2, received.size());
        fonts.close();
        profiles.updateActiveProfile(new FontProfile("After close", 21, true, 1)); drain();
        assertEquals(2, received.size()); assertFalse(fonts.available());
        executor.shutdownNow();
    }

    private static void drain() throws Exception {
        UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
        com.jlshell.terminal.support.SwingExecutors.runOnEdtAsync(() -> {}).get(10, TimeUnit.SECONDS);
    }
    private static class Settings implements AppSettingsService {
        final Map<String, String> values = new ConcurrentHashMap<>();
        volatile int reads;
        public Optional<String> get(String key) { reads++; return Optional.ofNullable(values.get(key)); }
        public void set(String key, String value) { values.put(key, value); }
        public void remove(String key) { values.remove(key); }
    }
}
