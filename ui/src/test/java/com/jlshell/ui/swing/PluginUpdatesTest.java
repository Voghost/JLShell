package com.jlshell.ui.swing;

import com.jlshell.plugin.api.PluginCompatibilityStatus;
import com.jlshell.plugin.api.PluginMetadata;
import com.jlshell.plugin.api.PluginScope;
import com.jlshell.ui.service.I18nService;
import com.sun.net.httpserver.HttpServer;
import java.awt.Component;
import java.awt.Container;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static com.jlshell.ui.swing.PluginUpdates.State.*;
import static org.junit.jupiter.api.Assertions.*;

class PluginUpdatesTest {
    @Test void comparesSemverWithoutAllowingReinstallOrDowngrade() {
        assertEquals(CURRENT, PluginUpdates.compare("1.0.1", "1.0.1"));
        assertEquals(CURRENT, PluginUpdates.compare("1.0.1+mac", "1.0.1+win"));
        assertEquals(UPDATE, PluginUpdates.compare("1.0.9", "1.0.10"));
        assertEquals(UPDATE, PluginUpdates.compare("1.0.1-beta.2", "1.0.1"));
        assertEquals(LOCAL_NEWER, PluginUpdates.compare("1.0.1", "1.0.1-beta.5"));
        assertEquals(UNKNOWN, PluginUpdates.compare("legacy", "1.0.1"));
        assertFalse(CURRENT.actionable());
        assertFalse(LOCAL_NEWER.actionable());
        assertFalse(UNKNOWN.actionable());
        assertTrue(UPDATE.actionable());
        assertTrue(INSTALL.actionable());
    }

    @Test @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void checksAllPagesAndDisablesSameVersionEvenWhenInventoryIsLate() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/plugins", exchange -> {
            boolean second = String.valueOf(exchange.getRequestURI().getQuery()).contains("page=1");
            String body = exchange.getRequestURI().getPath().endsWith("/plugins") ? """
                    {"number":%d,"totalPages":2,"content":[{"pluginId":"test.%s","displayName":"Example",
                     "scope":"PROGRAM","author":"Example","latestVersion":"1.0.1"}]}
                    """.formatted(second ? 1 : 0, second ? "older" : "current") : """
                    {"versions":[{"version":"1.0.1","status":"APPROVED","size":100}]}
                    """;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        var inventory = new CompletableFuture<List<SwingPluginSettingsPage.Entry>>();
        var type = SwingPluginSettingsPage.Runtime.class;
        var runtime = (SwingPluginSettingsPage.Runtime) java.lang.reflect.Proxy.newProxyInstance(
                type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                    if ("entries".equals(method.getName())) return inventory;
                    throw new AssertionError(method.getName());
                });
        Locale previous = Locale.getDefault();
        server.start();
        try {
            var page = edt(() -> {
                SwingTheme.install(com.jlshell.ui.theme.AppTheme.DARK, "#8855ff", null, 13);
                return new SwingPluginSettingsPage("http://127.0.0.1:" + server.getAddress().getPort(),
                        "0.2.10", new I18nService(Locale.CHINA), runtime);
            });
            try {
                await(() -> find(page, "plugins.install") != null);
                assertFalse(edt(() -> find(page, "plugins.install").isEnabled()));
                inventory.complete(List.of(entry("current", "1.0.1"), entry("older", "1.0.0")));
                await(() -> "已是最新版本".equals(find(page, "plugins.install").getText()));
                edt(() -> {
                    assertFalse(find(page, "plugins.install").isEnabled());
                    var header = (JComponent) page.getClientProperty("jlshell.header");
                    assertTrue(find(header, "settings.pluginTab.1").getText().contains("1 个可更新"));
                    find(header, "settings.pluginTab.1").doClick();
                    var list = (JList<?>) component(page, "plugins.installedList");
                    list.setSelectedIndex(1);
                    var link = find(page, "plugins.viewUpdate");
                    assertTrue(link.isVisible());
                    link.doClick();
                    return true;
                });
                await(() -> find(page, "plugins.install") != null && find(page, "plugins.install").isEnabled());
                assertEquals("更新", edt(() -> find(page, "plugins.install").getText()));
                assertEquals("1.0.0 → 1.0.1", edt(() -> find(page, "plugins.install").getToolTipText()));
                edt(() -> {
                    ((JList<?>) component(page, "plugins.marketList")).setSelectedIndex(0);
                    return true;
                });
                await(() -> find(page, "plugins.install") != null);
                assertFalse(edt(() -> find(page, "plugins.install").isEnabled()));
            } finally { edt(() -> { page.close(); return true; }); }
        } finally { server.stop(0); Locale.setDefault(previous); }
    }

    private static SwingPluginSettingsPage.Entry entry(String id, String version) {
        return new SwingPluginSettingsPage.Entry(new PluginMetadata("test." + id, id, version, "Example",
                PluginScope.PROGRAM, "0.2.4", "", PluginCompatibilityStatus.COMPATIBLE, "", ""), true, null, null);
    }

    private static AbstractButton find(Component c, String name) {
        return (AbstractButton) component(c, name);
    }

    private static Component component(Component c, String name) {
        if (name.equals(c.getName())) return c;
        if (c instanceof Container parent) for (var child : parent.getComponents()) {
            var hit = component(child, name);
            if (hit != null) return hit;
        }
        return null;
    }

    private static void await(Supplier<Boolean> condition) throws Exception {
        for (int n = 0; n < 200; n++) {
            if (edt(condition)) return;
            Thread.sleep(25);
        }
        fail("Plugin page did not settle");
    }

    private static <T> T edt(Supplier<T> action) throws Exception {
        var task = new FutureTask<>(action::get);
        SwingUtilities.invokeLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }
}
