package com.jlshell.ui.swing;

import com.jlshell.core.service.AppSettingsService;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.support.UiThread;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.theme.ThemeService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class SwingPreferencesLoadingTest {
    @BeforeAll static void toolkit() throws Exception {
        edt(() -> { SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13); return null; });
    }

    @Test void searchLoadsOnlyVisitedPagesAndRetainsUnsavedEditors() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        AtomicInteger initialLoads = new AtomicInteger(), secondLoads = new AtomicInteger();
        var finished = new CompletableFuture<Void>();
        try {
            com.jlshell.ui.support.UiThread.run(() -> {
                try {
                    var settings = new AppSettingsService() {
                        public Optional<String> get(String key) { return Optional.empty(); }
                        public void set(String key, String value) {}
                        public void remove(String key) {}
                    };
                    var registry = new ColorSchemeRegistry(null, null) {
                        @Override public Optional<TerminalColorScheme> findByName(String name) { return Optional.empty(); }
                    };
                    var themes = new ThemeService(settings, registry, executor);
                    var unused = new SwingPreferencesDialog.Page(0, "Unvisited", null, "unused", () -> {
                        throw new AssertionError("An unvisited page must not be initialized");
                    });
                    var initial = new SwingPreferencesDialog.Page(1, "Initial", "Appearance", "initial-search", () -> {
                        initialLoads.incrementAndGet();
                        return CompletableFuture.completedFuture(() -> {
                            JTextField editor = new JTextField("original"); editor.setName("lazy.editor");
                            JPanel content = new JPanel(); content.add(editor); return content;
                        });
                    });
                    var second = new SwingPreferencesDialog.Page(2, "Second", null, "needle", () -> {
                        secondLoads.incrementAndGet();
                        return CompletableFuture.completedFuture(() -> {
                            JTextField editor = new JTextField("second"); editor.setName("lazy.second");
                            JPanel content = new JPanel(); content.add(editor); return content;
                        });
                    });
                    SwingPreferencesDialog.showAsync(java.util.List.of(initial, unused, second), 1,
                            new I18nService(Locale.ENGLISH), themes, com.jlshell.plugin.api.ui.ObservableValue.constant(false),
                            () -> CompletableFuture.completedFuture(null), () -> CompletableFuture.completedFuture(null))
                            .whenComplete((ignored, error) -> {
                                if (error != null) finished.completeExceptionally(error); else finished.complete(null);
                            });
                } catch (Throwable failure) { finished.completeExceptionally(failure); }
            });
            JDialog dialog = await(() -> java.util.Arrays.stream(Window.getWindows())
                    .filter(w -> w instanceof JDialog && w.isShowing() && "jlshell.settings".equals(w.getName()))
                    .map(JDialog.class::cast).findFirst().orElse(null));
            assertEquals(1, initialLoads.get()); assertEquals(0, secondLoads.get());
            JTextField editor = edt(() -> (JTextField) named(dialog, "lazy.editor"));
            edt(() -> { editor.setText("unsaved"); return null; });
            edt(() -> {
                JTree tree = (JTree) named(dialog, "settings.tree");
                var group = tree.getPathForRow(0);
                assertTrue(tree.isExpanded(group));
                var row = tree.getRowBounds(0);
                for (int x : new int[]{row.x - 10, row.x + 36}) {
                    click(tree, x, row.y + row.height / 2);
                    assertTrue(tree.isCollapsed(group), "first group must stay collapsed at x=" + x);
                    click(tree, x, row.y + row.height / 2);
                    assertTrue(tree.isExpanded(group));
                    assertSame(editor, named(dialog, "lazy.editor"));
                }
                return null;
            });
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
            edt(() -> { ((JTextField) named(dialog, "settings.search")).setText("needle"); return null; });
            await(() -> named(dialog, "lazy.second"));
            assertEquals(1, secondLoads.get());
            edt(() -> { ((JTextField) named(dialog, "settings.search")).setText("initial-search"); return null; });
            Component returned = await(() -> named(dialog, "lazy.editor"));
            assertSame(editor, returned);
            assertEquals("unsaved", edt(editor::getText));
            assertEquals(1, initialLoads.get());
            edt(() -> { dialog.dispose(); return null; });
            finished.get(10, TimeUnit.SECONDS);
        } finally {
            edt(() -> { for (Window window : Window.getWindows()) if ("jlshell.settings".equals(window.getName())) window.dispose(); return null; });
            executor.shutdownNow();
        }
    }

    private static void click(JTree tree, int x, int y) {
        for (int event : new int[]{java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.MOUSE_RELEASED,
                java.awt.event.MouseEvent.MOUSE_CLICKED}) {
            tree.dispatchEvent(new java.awt.event.MouseEvent(tree, event, System.currentTimeMillis(), 0, x, y,
                    1, false, java.awt.event.MouseEvent.BUTTON1));
        }
    }

    private static Component named(Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof Container parent) for (Component child : parent.getComponents()) {
            Component found = named(child, name); if (found != null) return found;
        }
        return null;
    }
    private static <T> T await(Supplier<T> action) throws Exception {
        for (int i = 0; i < 200; i++) {
            T value = edt(action); if (value != null) return value;
            Thread.sleep(25);
        }
        throw new AssertionError("Settings did not become ready");
    }
    private static <T> T edt(Supplier<T> action) throws Exception {
        return SwingExecutors.supplyOnEdtAsync(action).get(10, TimeUnit.SECONDS);
    }
}
