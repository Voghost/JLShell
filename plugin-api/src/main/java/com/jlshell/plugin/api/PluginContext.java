package com.jlshell.plugin.api;

import java.util.function.Supplier;
import javax.swing.JComponent;
import com.jlshell.plugin.api.ui.ObservableValue;

import java.util.Locale;
import java.util.Optional;

import com.jlshell.plugin.api.rpc.CapabilityBus;
import com.jlshell.plugin.api.rpc.CapabilityRegistry;
import com.jlshell.plugin.api.event.HostEvents;
import com.jlshell.plugin.api.security.PluginAccessPolicy;
import com.jlshell.plugin.api.storage.PluginStorage;
import com.jlshell.plugin.api.storage.SecureStorage;


/**
 * Runtime context passed to a plugin on {@link JlShellPlugin#activate(PluginContext)}.
 */
public interface PluginContext extends com.jlshell.plugin.api.ui.FontAwareContext {

    /** Current theme name — "dark" or "light". */
    /** Optional host interaction services, scoped to this plugin's lifecycle. */
    default com.jlshell.plugin.api.host.HostExtensions host() {
        return com.jlshell.plugin.api.host.HostExtensions.unavailable();
    }

    String themeName();

    /** Observable theme name — plugins can listen for changes. */
    ObservableValue<String> themeNameProperty();

    /** Current locale. */
    Locale locale();

    /** Observable locale — plugins can listen for changes. */
    ObservableValue<Locale> localeProperty();

    /** SSH session capabilities, present only when connected to an SSH host. */
    Optional<SshSessionContext> sshSession();

    /** Open a new workspace tab with the given title and Swing component factory. */
    default void openTab(String title, Supplier<JComponent> content) {
        openSwingTab(title, content);
    }

    /** 原生 Swing 页能力；未支持此能力的上下文返回 false，插件应检查宿主能力。 */
    default boolean supportsSwingViews() { return false; }

    /** 工厂只在 EDT 执行。页面可实现 AutoCloseable，在标签移除/会话关闭时释放资源。 */
    default void openSwingTab(String title, Supplier<JComponent> content) {
        throw new UnsupportedOperationException("This host does not support Swing plugin views");
    }

    /** Close the tab that was opened by this plugin, if any. */
    void closeTab();

    /** Update the title of the tab opened by this plugin. */
    void updateTabTitle(String title);

    /** Resolve an i18n key from the host application's resource bundle. Returns fallback if key is missing. */
    String resolveI18n(String key, String fallback);

    /**
     * Publishes a short user-facing summary for this session. The host may retain it in the
     * notification center or display a system alert. Omit credentials, file contents and command
     * output. Delivery is optional and does not imply user acknowledgement.
     */
    void showNotification(String message, NotificationLevel level);

    /** 该会话的能力注册表。旧插件不调用此方法；default 返回 no-op 空 registry，调用也安全。 */
    default CapabilityRegistry capabilityRegistry() {
        return CapabilityRegistry.empty();
    }

    /** 能力总线：用于调用其他插件注册的能力。旧 host 无总线时返回 null，调用方应检查。 */
    default CapabilityBus capabilityBus() {
        return null;
    }

    /** 插件持久存储代理。旧 host 无存储时返回 null，插件应检查后再使用。 */
    default PluginStorage storage() {
        return null;
    }

    default SecureStorage secureStorage() {
        return SecureStorage.unavailable();
    }

    default HostEvents hostEvents() {
        return HostEvents.unavailable();
    }

    default PluginAccessPolicy accessPolicy() {
        return PluginAccessPolicy.allowAll();
    }

    /** Log a message at DEBUG level. Tagged with the plugin's id for filtering. */
    default void debug(String message) {}

    /** Log a message at INFO level. */
    default void info(String message) {}

    /** Log a message at WARN level. */
    default void warn(String message) {}

    /** Log a message at ERROR level. */
    default void error(String message) {}

    /** Log a message at ERROR level with an exception. */
    default void error(String message, Throwable t) {}
}
