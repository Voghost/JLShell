package com.jlshell.app;

import com.jlshell.core.support.RecentApplicationLogs;
import com.jlshell.plugin.api.NotificationLevel;
import com.jlshell.plugin.loader.DefaultPluginContext;
import com.jlshell.plugin.loader.PluginNotifications;
import com.jlshell.program.plugin.loader.DefaultProgramPluginContext;
import com.jlshell.ui.service.I18nService;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopNotificationsTest {
    @Test void nativeNotificationsUseOnlyTheLaunchingAppBundle() {
        assertNull(MacNotifications.library(java.nio.file.Path.of("/usr/bin/java")));
        assertNull(MacNotifications.library(java.nio.file.Path.of("/Other.app/Contents/MacOS/Other")));
        assertNotNull(MacNotifications.library(java.nio.file.Path.of("/JLShell 2.app/Contents/MacOS/JLShell")));
        for (String name : List.of("JLShell", "JLShellPreview")) {
            var contents = java.nio.file.Path.of("/Applications", name + ".app", "Contents");
            assertEquals(contents.resolve("Frameworks/libjlshellnotifications.dylib"),
                    MacNotifications.library(contents.resolve("MacOS").resolve(name)));
        }
    }

    @Test @SuppressWarnings("unchecked")
    void agentApprovalUsesAFixedSummaryAndExpiresWithoutASecondNotification() throws Exception {
        var logs = RecentApplicationLogs.shared();
        SwingUtilities.invokeAndWait(() -> {
            var panel = new JPanel();
            var approval = UUID.randomUUID();
            panel.putClientProperty("jlshell.focusNotification", (Predicate<UUID>) approval::equals);
            PluginNotifications.attachAgent(panel, "other", "private-session", "agent-tab");
            assertNull(panel.getClientProperty("jlshell.approvalPublisher"));
            PluginNotifications.attachAgent(panel, "com.jlshell.agent.program", "private-session", "agent-tab");
            var publish = (BiConsumer<UUID, Boolean>) panel.getClientProperty("jlshell.approvalPublisher");
            try {
                publish.accept(approval, true);
                var pending = logs.snapshot().getFirst();
                assertEquals(new RecentApplicationLogs.Plugin("private-session", "agent-tab", approval), pending.target());
                assertEquals("JLShell AI", pending.message());
                assertTrue(PluginNotifications.focusTurn(panel, ((RecentApplicationLogs.Plugin) pending.target()).turn()));
                String key = DesktopNotifications.summaryKey(pending);
                assertEquals("notifications.ai.approval", key);
                for (var locale : List.of(Locale.CHINA, Locale.US)) {
                    var i18n = new I18nService(locale);
                    assertNotEquals(key, i18n.get(key));
                    assertFalse(i18n.get(key).contains("private-session"));
                }
                logs.markRead(pending);
                publish.accept(approval, false);
                assertTrue(logs.snapshot().stream().noneMatch(e -> pending.target().equals(e.target())));
            } finally {
                logs.clear(null);
            }
        });
    }

    @Test void bothSdkContextsDeliverAndOnlyFixedTextLeavesTheApp() {
        var logs = RecentApplicationLogs.shared();
        var agent = new DefaultProgramPluginContext("com.jlshell.agent.program", null, null, null, null);
        var other = new DefaultPluginContext("example", Optional.empty(), null);
        try {
            agent.showNotification("JLShell AI", NotificationLevel.INFO);
            assertNull(logs.snapshot().getFirst().target(), "An older agent has no turn identifier");
            assertEquals("notifications.ai.done", DesktopNotifications.summaryKey(logs.snapshot().getFirst()));
            agent.showNotification("JLShell AI", NotificationLevel.ERROR);
            assertEquals("notifications.ai.failed", DesktopNotifications.summaryKey(logs.snapshot().getFirst()));
            other.showNotification("JLShell AI", NotificationLevel.INFO);
            assertEquals(RecentApplicationLogs.Category.PLUGIN, logs.snapshot().getFirst().category());
            assertNull(DesktopNotifications.summaryKey(logs.snapshot().getFirst()));
            other.showNotification("user@private.invalid:22", NotificationLevel.WARNING);
            logs.append(Instant.now(), "ERROR", "Connection", "user@private.invalid:22");
            logs.append(Instant.now(), "SUCCESS", "Transfer", "/private/some.file");
            logs.append(Instant.now(), "ERROR", "Transfer", "/private/some.file");
            for (var locale : List.of(Locale.CHINA, Locale.US)) {
                var i18n = new I18nService(locale);
                for (var entry : logs.snapshot()) {
                    if (!entry.important()) continue;
                    String key = DesktopNotifications.summaryKey(entry);
                    assertNotNull(key);
                    String body = i18n.get(key);
                    assertNotEquals(key, body);
                    assertFalse(body.contains("private"));
                    assertTrue(DesktopNotifications.command("Mac OS X", body).isEmpty());
                    assertEquals(List.of("notify-send", "--app-name=JLShell", "--", "JLShell", body),
                            DesktopNotifications.command("Linux", body));
                    assertTrue(DesktopNotifications.command("Windows 11", body).isEmpty());
                }
            }
        } finally {
            logs.clear(null);
        }
    }
}
