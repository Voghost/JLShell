package com.jlshell.plugin.loader;

import com.jlshell.core.support.RecentApplicationLogs;
import com.jlshell.plugin.api.NotificationLevel;

import java.time.Instant;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import javax.swing.JComponent;

/** Shared by the session and program SDK contexts. Do not forward diagnostic logs. */
public final class PluginNotifications {
    private static final String AGENT = "com.jlshell.agent.program";
    public static final String AGENT_SETTINGS = "settings:" + AGENT;
    private PluginNotifications() {}

    public static void publish(String pluginId, String message, NotificationLevel level) {
        publish(pluginId, message, level, new RecentApplicationLogs.Plugin(null, pluginId, null));
    }

    static void publish(String pluginId, String message, NotificationLevel level, RecentApplicationLogs.Plugin target) {
        if (message == null || message.isBlank() || level == null) return;
        boolean agent = AGENT.equals(pluginId) && "JLShell AI".equals(message)
                && level != NotificationLevel.WARNING;
        // Older agents publish the same text from multiple independent conversations.
        if (agent && target.turn() == null) target = null;
        String severity = agent && level == NotificationLevel.INFO ? "SUCCESS" : level.name();
        RecentApplicationLogs.shared().append(Instant.now(), severity, agent ? "AI" : "Plugin",
                agent ? message : pluginId + " · " + message, target);
    }

    /** Optional Swing bridge for SDK 2.2. Only opaque tokens cross the boundary, never an approval callback. */
    public static void attachAgent(JComponent view, String pluginId, String sessionId, String pageId) {
        if (!AGENT.equals(pluginId) || !(view.getClientProperty("jlshell.focusNotification") instanceof Predicate<?>)) return;
        BiConsumer<UUID, NotificationLevel> publisher = (turn, level) ->
                publish(AGENT, "JLShell AI", level, new RecentApplicationLogs.Plugin(sessionId, pageId, turn));
        view.putClientProperty("jlshell.notificationPublisher", publisher);
        BiConsumer<UUID, Boolean> approvals = (id, pending) -> {
            if (id == null || pending == null) return;
            var target = new RecentApplicationLogs.Plugin(sessionId, pageId, id);
            var logs = RecentApplicationLogs.shared();
            if (pending) logs.append(Instant.now(), "PENDING", "AI", "JLShell AI", target);
            else logs.dismissApproval(target);
        };
        view.putClientProperty("jlshell.approvalPublisher", approvals);
    }

    @SuppressWarnings("unchecked")
    public static boolean focusTurn(JComponent view, UUID turn) {
        if (turn == null) return true;
        if (!(view.getClientProperty("jlshell.focusNotification") instanceof Predicate<?> handler)) return false;
        try { return ((Predicate<UUID>) handler).test(turn); }
        catch (RuntimeException | LinkageError ignored) { return false; }
    }
}
