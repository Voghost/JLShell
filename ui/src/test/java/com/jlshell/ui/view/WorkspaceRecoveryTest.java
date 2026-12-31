package com.jlshell.ui.view;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.service.AppSettingsService;
import com.jlshell.data.crypto.AesGcmCredentialCipher;
import com.jlshell.data.service.EncryptedAppSettingsService;
import com.jlshell.terminal.model.TerminalHistory;
import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.model.WorkspacePage;
import com.jlshell.ui.model.WorkspaceTabs;
import com.jlshell.ui.support.UiThread;
import com.jlshell.ui.swing.WorkspaceLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.crypto.KeyGenerator;
import javax.swing.JPanel;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkspaceRecoveryTest {
    private static final ConnectionProfile SSH = new ConnectionProfile("same", "test", "example.org", 22,
            "user", null, null, null, null, false, null, ConnectionType.SSH, null, null);

    private static class Settings implements AppSettingsService {
        final HashMap<String, String> values = new HashMap<>();
        public Optional<String> get(String key) { return Optional.ofNullable(values.get(key)); }
        public void set(String key, String value) { values.put(key, value); }
        public void remove(String key) { values.remove(key); }
    }

    @Test void stableKeySurvivesReconnectAndDoesNotDependOnProfileOrPosition() {
        var pages = new WorkspaceTabs();
        var current = new WorkspacePage("SSH");
        current.getProperties().put("connectionProfile", SSH);
        var previous = offline("old", "hello");
        pages.add(previous);
        pages.add(current);
        assertNotEquals(WorkspaceRecovery.key(previous), WorkspaceRecovery.key(current));
        assertNull(WorkspaceRecovery.key(new WorkspacePage("private")));
        var replacement = new WorkspacePage("SSH");
        replacement.getProperties().put("connectionProfile", SSH);
        previous.bind(replacement);
        pages.replace(previous, replacement);
        assertEquals("old", WorkspaceRecovery.key(replacement));
        assertSame(replacement, pages.selected());
        pages.reorder(List.of(current, replacement));
        assertEquals(1, pages.selectedIndex());
        assertFalse(previous.getProperties().containsKey("workspace.owner"));
    }

    private static WorkspaceRecovery.OfflinePage offline(String key, String output) {
        return new WorkspaceRecovery.OfflinePage(SSH, new WorkspaceRecovery.Terminal(key, SSH.id(), output, "/tmp", null));
    }

    @Test void encryptedSnapshotAndOrderedCloseAcrossReads() throws Exception {
        var store = new Settings();
        var secure = new EncryptedAppSettingsService(store,
                new AesGcmCredentialCipher(KeyGenerator.getInstance("AES").generateKey()));
        var writer = new WorkspaceRecovery(secure);
        var a = offline("a", "first-output");
        var b = offline("b", "second-output");
        var node = new WorkspaceLayout.Node(List.of("a", "b"), "b", 1, .5, null, null);
        var both = new WorkspaceRecovery.Snapshot(List.of(a.terminal, b.terminal), List.of("db"),
                new WorkspaceLayout(node, "b", "db", null));
        writer.enqueue(both).get(5, TimeUnit.SECONDS);
        assertEquals(both, new WorkspaceRecovery(secure).read());
        assertEquals(1, store.values.size());
        assertFalse(store.values.values().iterator().next().contains("second-output"));
        var last = new WorkspaceRecovery.Snapshot(List.of(b.terminal), List.of(), null);
        writer.enqueue(last);
        writer.enqueue(both);
        writer.enqueue(last).get(5, TimeUnit.SECONDS);
        assertEquals(last, new WorkspaceRecovery(secure).read());
        writer.enqueue(new WorkspaceRecovery.Snapshot(List.of(), List.of(), null)).join();
        assertNull(new WorkspaceRecovery(secure).read());
        assertTrue(store.values.isEmpty());
    }

    @Test void readsPreTimestampWorkspacesWithoutInventingTimes() throws Exception {
        var secure = new EncryptedAppSettingsService(new Settings(),
                new AesGcmCredentialCipher(KeyGenerator.getInstance("AES").generateKey()));
        secure.set("workspace.open.v1", """
                {"terminals":[{"key":"a","profileId":"same","history":"old\\n────────────────────────\\nnew"}],"programs":[]}
                """);
        var saved = new WorkspaceRecovery(secure).read().terminals().getFirst().transcript();
        assertEquals(List.of(new TerminalHistory.Session("old", 0, 0),
                new TerminalHistory.Session("new", 0, 0)), saved.sessions());
    }

    @Test @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void persistsShutdownTimeWithoutReplacingAnEarlierShellExitOrPriorSession() throws Exception {
        var secure = new EncryptedAppSettingsService(new Settings(),
                new AesGcmCredentialCipher(KeyGenerator.getInstance("AES").generateKey()));
        var previous = TerminalHistory.EMPTY.append("old").disconnected(1000).resumed(3000);
        long started = System.currentTimeMillis();
        UiThread.supplyAsync(() -> {
            var view = WorkbenchUiSmokeTest.workbench();
            try {
                var recovery = new WorkspaceRecovery(secure);
                var tabs = new WorkspaceTabs();
                for (long exitedAt : new long[]{5000, 0}) {
                    var page = new WorkspacePage("local");
                    var handle = Proxy.newProxyInstance(TerminalViewHandle.class.getClassLoader(),
                            new Class<?>[]{TerminalViewHandle.class}, (proxy, method, args) -> switch (method.getName()) {
                                case "historySnapshot" -> "current";
                                case "disconnectedAtMillis" -> exitedAt;
                                default -> null;
                            });
                    page.getProperties().put("connectionProfile", SSH);
                    page.getProperties().put("localHandle", handle);
                    page.getProperties().put("previousHistory", previous);
                    tabs.add(page);
                    view.addTab(page, page.getText(), new JPanel(), () -> {});
                }
                recovery.start(view, tabs, Set.of());
                return recovery.stop(view);
            } finally {
                view.close();
            }
        }).get(15, TimeUnit.SECONDS).get(10, TimeUnit.SECONDS);
        var saved = new WorkspaceRecovery(secure).read().terminals();
        assertEquals(previous.append("current").disconnected(5000), saved.getFirst().transcript());
        var at = saved.getLast().transcript().sessions().getLast().disconnectedAt();
        assertTrue(at >= started && at <= System.currentTimeMillis());
    }

    @Test @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void closingPageIsExcludedEvenWhileTransportIsStillDisconnecting() throws Exception {
        var secure = new EncryptedAppSettingsService(new Settings(),
                new AesGcmCredentialCipher(KeyGenerator.getInstance("AES").generateKey()));
        var b = offline("b", "second-output");
        UiThread.supplyAsync(() -> {
            var view = WorkbenchUiSmokeTest.workbench();
            try {
                var recovery = new WorkspaceRecovery(secure);
                var tabs = new WorkspaceTabs();
                var a = offline("a", "first-output");
                for (var page : List.of(a, b)) {
                    tabs.add(page);
                    view.addTab(page, page.getText(), new JPanel(), () -> {});
                }
                view.selectTab(b, false);
                recovery.start(view, tabs, Set.of(a));
                return recovery.stop(view);
            } finally {
                view.close();
            }
        }).get(15, TimeUnit.SECONDS).get(10, TimeUnit.SECONDS);
        var saved = new WorkspaceRecovery(secure).read();
        assertEquals(List.of(b.terminal), saved.terminals());
        assertEquals(List.of("b"), saved.layout().keys());
        assertEquals("b", saved.layout().active());
    }
}
