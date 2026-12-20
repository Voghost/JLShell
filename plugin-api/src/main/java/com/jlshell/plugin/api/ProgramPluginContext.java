package com.jlshell.plugin.api;

import com.jlshell.plugin.api.ui.ObservableValue;

import java.util.Locale;

import com.jlshell.plugin.api.rpc.CapabilityBus;
import com.jlshell.plugin.api.rpc.CapabilityRegistry;
import com.jlshell.plugin.api.event.HostEvents;
import com.jlshell.plugin.api.connection.ProgramConnectionIntegration;
import com.jlshell.plugin.api.project.ProjectIntegration;
import com.jlshell.plugin.api.security.PluginAccessPolicy;
import com.jlshell.plugin.api.session.ProgramSessionIntegration;
import com.jlshell.plugin.api.storage.PluginStorage;
import com.jlshell.plugin.api.storage.SecureStorage;
import com.jlshell.program.api.AccountSessionService;



public interface ProgramPluginContext extends com.jlshell.plugin.api.ui.FontAwareContext {

    /** Optional host interaction services, scoped to this plugin's lifecycle. */
    default com.jlshell.plugin.api.host.HostExtensions host() {
        return com.jlshell.plugin.api.host.HostExtensions.unavailable();
    }

    default com.jlshell.program.api.ProgramWorkspaceService workspace() { return com.jlshell.program.api.ProgramWorkspaceService.unavailable(); }

    String themeName();

    ObservableValue<String> themeNameProperty();

    Locale locale();

    ObservableValue<Locale> localeProperty();

    CapabilityRegistry capabilityRegistry();

    CapabilityBus capabilityBus();

    PluginStorage storage();

    default SecureStorage secureStorage() { return SecureStorage.unavailable(); }

    default ProjectIntegration projectIntegration() { return ProjectIntegration.unavailable(); }

    default HostEvents hostEvents() { return HostEvents.unavailable(); }

    /**
     * Register a session surface owned by this Program plugin.
     *
     * <p>The host creates a short-lived {@link PluginContext} for each activated SSH session
     * contribution and revokes it when the session, plugin, or application stops.</p>
     */
    default ProgramSessionIntegration sessionIntegration() {
        return ProgramSessionIntegration.unavailable();
    }

    /**
     * 注册连接建立前的本地回环路由。宿主不会向插件暴露 SSH 凭据，且只接受回环目标。
     */
    default ProgramConnectionIntegration connectionIntegration() {
        return ProgramConnectionIntegration.unavailable();
    }

    /**
     * 宿主账号会话网关。令牌保留在宿主的加密存储中；插件仅可读取状态并请求受限同源 API。
     */
    default AccountSessionService accountSession() {
        return AccountSessionService.unavailable();
    }

    default PluginAccessPolicy accessPolicy() { return PluginAccessPolicy.allowAll(); }

    String resolveI18n(String key, String fallback);

    /**
     * Publishes a short user-facing summary for this program plugin. The host may retain it
     * in the notification center or display a system alert. Omit credentials, file contents
     * and command output. Delivery is optional and does not imply user acknowledgement.
     */
    void showNotification(String message, NotificationLevel level);

    default void debug(String message) {}

    default void info(String message) {}

    default void warn(String message) {}

    default void error(String message) {}

    default void error(String message, Throwable t) {}
}
