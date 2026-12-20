package com.jlshell.plugin.loader;

import com.jlshell.core.support.MutableValue;
import com.jlshell.plugin.api.ui.ObservableValue;

import java.util.Locale;
import java.util.Optional;

import com.jlshell.plugin.api.NotificationLevel;
import com.jlshell.plugin.api.PluginContext;
import com.jlshell.plugin.api.SshSessionContext;
import com.jlshell.plugin.api.event.HostEvents;
import com.jlshell.plugin.api.rpc.CapabilityBus;
import com.jlshell.plugin.api.rpc.CapabilityRegistry;
import com.jlshell.plugin.api.security.PluginAccessPolicy;
import com.jlshell.plugin.api.storage.PluginStorage;
import com.jlshell.plugin.api.storage.SecureStorage;


import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DefaultPluginContext implements PluginContext {

    private static final Logger hostLog = LoggerFactory.getLogger("jlshell.plugin");

    private final String pluginId;
    private final String sessionId;
    private final CapabilityRegistry registry;
    private final CapabilityBus capabilityBus;
    private final PluginStorage storage;
    private SecureStorage secureStorage;
    private final MutableValue<String> themeName = new MutableValue<>("dark");
    private final MutableValue<Locale> locale = new MutableValue<>(Locale.getDefault());
    private final Optional<SshSessionContext> sshSession;
    private final Callbacks callbacks;
    private HostEvents hostEvents = HostEvents.unavailable();
    private PluginAccessPolicy accessPolicy = PluginAccessPolicy.allowAll();
    private ScopedPluginFonts fonts;
    private final ScopedHostExtensions host;
    @Override public com.jlshell.plugin.api.host.HostExtensions host() { return host; }

    @Override public com.jlshell.plugin.api.ui.PluginFonts fonts() {
        return fonts == null ? com.jlshell.plugin.api.ui.PluginFonts.unavailable() : fonts;
    }

    void attachFonts(ScopedPluginFonts fonts) {
        if (this.fonts == null) this.fonts = fonts;
        else fonts.close();
    }

    public interface Callbacks {
        default String notificationPageId() { return null; }
        void openTab(String title, java.util.function.Supplier<javax.swing.JComponent> content);
        default boolean supportsSwingViews() { return false; }
        default void openSwingTab(String title, java.util.function.Supplier<javax.swing.JComponent> content) {
            throw new UnsupportedOperationException("Swing views unavailable");
        }
        void closeTab();
        void updateTabTitle(String title);
        String resolveI18n(String key, String fallback);
    }

    public DefaultPluginContext(String pluginId, String sessionId,
                                CapabilityRegistry registry, CapabilityBus capabilityBus,
                                PluginStorage storage,
                                SecureStorage secureStorage,
                                Optional<SshSessionContext> sshSession, Callbacks callbacks) {
        this.pluginId = pluginId;
        this.sessionId = sessionId;
        this.host = new ScopedHostExtensions(sessionId,pluginId);
        this.registry = registry;
        this.capabilityBus = capabilityBus;
        this.storage = storage;
        this.secureStorage = secureStorage == null ? SecureStorage.unavailable() : secureStorage;
        this.sshSession = sshSession;
        this.callbacks = callbacks;
    }

    public DefaultPluginContext(String pluginId, String sessionId,
                                CapabilityRegistry registry, CapabilityBus capabilityBus,
                                PluginStorage storage,
                                Optional<SshSessionContext> sshSession, Callbacks callbacks) {
        this(pluginId, sessionId, registry, capabilityBus, storage, SecureStorage.unavailable(), sshSession, callbacks);
    }

    public DefaultPluginContext(String pluginId, String sessionId,
                                CapabilityRegistry registry, CapabilityBus capabilityBus,
                                Optional<SshSessionContext> sshSession, Callbacks callbacks) {
        this(pluginId, sessionId, registry, capabilityBus, null, sshSession, callbacks);
    }

    public DefaultPluginContext(String pluginId, String sessionId,
                                CapabilityRegistry registry,
                                Optional<SshSessionContext> sshSession, Callbacks callbacks) {
        this(pluginId, sessionId, registry, null, sshSession, callbacks);
    }

    public DefaultPluginContext(String pluginId, Optional<SshSessionContext> sshSession, Callbacks callbacks) {
        this(pluginId, null, CapabilityRegistry.empty(), sshSession, callbacks);
    }

    public String sessionId() {
        return sessionId;
    }

    @Override
    public CapabilityRegistry capabilityRegistry() {
        if (registry instanceof CapabilityRegistryImpl impl) {
            return new PluginCapabilityRegistryView(impl, pluginId);
        }
        return registry;
    }

    @Override
    public CapabilityBus capabilityBus() {
        return capabilityBus;
    }

    @Override
    public PluginStorage storage() {
        return storage;
    }

    @Override
    public SecureStorage secureStorage() {
        return secureStorage;
    }

    @Override
    public HostEvents hostEvents() {
        return hostEvents;
    }

    @Override
    public PluginAccessPolicy accessPolicy() {
        return accessPolicy;
    }

    void attachRuntimeServices(HostEvents hostEvents, PluginAccessPolicy accessPolicy,
                               SecureStorage secureStorage) {
        this.hostEvents = hostEvents == null ? HostEvents.unavailable() : hostEvents;
        this.accessPolicy = accessPolicy == null ? PluginAccessPolicy.allowAll() : accessPolicy;
        if (secureStorage != null) {
            this.secureStorage = secureStorage;
        }
    }

    @Override
    public String themeName() {
        return themeName.get();
    }

    @Override
    public ObservableValue<String> themeNameProperty() {
        return themeName;
    }

    public MutableValue<String> writableThemeNameProperty() {
        return themeName;
    }

    @Override
    public Locale locale() {
        return locale.get();
    }

    @Override
    public ObservableValue<Locale> localeProperty() {
        return locale;
    }

    public MutableValue<Locale> writableLocaleProperty() {
        return locale;
    }

    public void disposeBindings() {
        host.close();
        if (fonts != null) fonts.close();
        themeName.unbind();
        locale.unbind();
        if (hostEvents instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception error) {
                hostLog.warn("[{}] Failed to close host event subscriptions", pluginId, error);
            }
        }
    }

    @Override
    public Optional<SshSessionContext> sshSession() {
        return sshSession;
    }

    @Override
    public void openTab(String title, java.util.function.Supplier<javax.swing.JComponent> content) {
        callbacks.openTab(title, content);
    }

    @Override public boolean supportsSwingViews() { return callbacks.supportsSwingViews(); }
    @Override public void openSwingTab(String title, java.util.function.Supplier<javax.swing.JComponent> content) {
        callbacks.openSwingTab(title, content);
    }

    @Override
    public void closeTab() {
        callbacks.closeTab();
    }

    @Override
    public void updateTabTitle(String title) {
        callbacks.updateTabTitle(title);
    }

    @Override
    public String resolveI18n(String key, String fallback) {
        return callbacks.resolveI18n(key, fallback);
    }

    @Override
    public void showNotification(String message, NotificationLevel level) {
        PluginNotifications.publish(pluginId, message, level, new com.jlshell.core.support.RecentApplicationLogs.Plugin(
                sessionId, callbacks == null ? null : callbacks.notificationPageId(), null));
    }

    @Override
    public void debug(String message) {
        hostLog.debug("[{}] {}", pluginId, message);
    }

    @Override
    public void info(String message) {
        hostLog.info("[{}] {}", pluginId, message);
    }

    @Override
    public void warn(String message) {
        hostLog.warn("[{}] {}", pluginId, message);
    }

    @Override
    public void error(String message) {
        hostLog.error("[{}] {}", pluginId, message);
    }

    @Override
    public void error(String message, Throwable t) {
        hostLog.error("[{}] {}", pluginId, message, t);
    }
}
