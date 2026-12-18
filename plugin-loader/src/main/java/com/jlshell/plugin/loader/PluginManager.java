package com.jlshell.plugin.loader;

import com.jlshell.core.support.MutableValue;
import com.jlshell.plugin.api.ui.ObservableValue;

import java.net.URL;
import java.net.URLClassLoader;
import com.jlshell.core.support.PerformanceTrace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.jlshell.plugin.api.JlShellPlugin;
import com.jlshell.plugin.api.PluginCompatibility;
import com.jlshell.plugin.api.PluginContext;
import com.jlshell.plugin.api.PluginScope;
import com.jlshell.plugin.api.PluginView;
import com.jlshell.plugin.api.security.PluginAccessDecision;
import com.jlshell.plugin.api.security.PluginAccessRequest;
import com.jlshell.plugin.api.security.PluginOperation;
import com.jlshell.plugin.api.storage.SecureStorage;
import com.jlshell.plugin.loader.store.PluginPackageValidator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers and manages plugin lifecycle.
 * Loads plugins from the classpath via ServiceLoader and from external directories.
 */
public class PluginManager {

    private static final Logger log = LoggerFactory.getLogger(PluginManager.class);
    private static final String GLOBAL_KEY = "__global__";
    private static final String DEFAULT_HOST_VERSION = "0.1.0";

    // 未知 sessionId 的共享只读空哨兵 registry：resolve/specs 返回空，禁止向其 register。
    // 任何 register 到此对象的调用都是调用方 bug（host 只经真实 session 桶的 DefaultPluginContext 注册）。
    private static final CapabilityRegistryImpl EMPTY_TRANSIENT = new CapabilityRegistryImpl();

    private final String userPluginsDir;
    private final String hostVersion;
    private final PluginEnablementService enablementService;
    private final PluginAccessController accessController = new PluginAccessController();
    private volatile Function<String, SecureStorage> secureStorageFactory;
    private com.jlshell.plugin.api.ui.PluginFonts fontService = com.jlshell.plugin.api.ui.PluginFonts.unavailable();

    /** Install before activating plugins. Existing context views keep their original service. */
    public void setFontService(com.jlshell.plugin.api.ui.PluginFonts fontService) {
        this.fontService = java.util.Objects.requireNonNull(fontService);
    }

    public ScopedPluginFonts fontsForContext() { return new ScopedPluginFonts(fontService); }
    private final List<PluginDescriptor> plugins = new ArrayList<>();
    private final List<URLClassLoader> externalClassLoaders = new ArrayList<>();
    private final Map<String, SessionPluginSet> activeBySession = new ConcurrentHashMap<>();
    private volatile boolean loaded = false;

    private final MutableValue<String> themeName = new MutableValue<>("dark");
    private final MutableValue<Locale> locale = new MutableValue<>(Locale.getDefault());
    /** UI 通过该版本号感知插件目录重新扫描，避免每个 Session 持有过期列表。 */
    private final MutableValue<Long> catalogRevision = new MutableValue<>(0L);

    public PluginManager(String userPluginsDir) {
        this(userPluginsDir, DEFAULT_HOST_VERSION, new PluginEnablementService());
    }

    public PluginManager(String userPluginsDir, String hostVersion) {
        this(userPluginsDir, hostVersion, new PluginEnablementService());
    }

    public PluginManager(String userPluginsDir, String hostVersion,
                         PluginEnablementService enablementService) {
        this.userPluginsDir = userPluginsDir;
        this.hostVersion = hostVersion == null || hostVersion.isBlank() ? DEFAULT_HOST_VERSION : hostVersion;
        this.enablementService = enablementService == null ? new PluginEnablementService() : enablementService;
    }

    public PluginManager() {
        this(System.getProperty("user.home") + "/.jlshell/plugins");
    }

    /**
     * 显式触发加载。通常由 {@link #ensureLoaded()} 在首次访问时自动调用，
     * 保留 public 仅供测试或特殊场景使用。
     */
    public void loadPlugins() { loadPlugins(null); }

    private void loadPlugins(PerformanceTrace parent) {
        var timing = parent == null ? PerformanceTrace.start("plugin-scan", "session")
                : parent.child("plugin-scan", "session");
        try {
            plugins.clear();
            timing.run("close-classloaders", this::closeExternalClassLoaders);
            loadFromClassLoader(Thread.currentThread().getContextClassLoader(), timing);
            loadFromExternalDirs(timing);
            catalogRevision.set(catalogRevision.get() + 1);
            log.info("Loaded {} plugin(s)", plugins.size());
            timing.finish("success");
        } catch (RuntimeException | Error error) { timing.failed(error); throw error; }
    }

    /**
     * 停用全部会话插件后重新扫描外部目录。
     * 商店安装或升级 SESSION 插件后调用，使新 JAR 在无需重启的情况下生效。
     */
    public synchronized void reloadPlugins() {
        deactivateAll();
        loaded = false;
        ensureLoaded();
    }

    /**
     * 延迟加载入口：首次访问插件列表/激活插件时才扫描 JAR。
     * 把 4.7MB sysmon JAR 的加载从启动路径移到首次开终端/插件 Tab。
     */
    public void ensureLoaded() { ensureLoaded(null); }

    public void ensureLoaded(PerformanceTrace parent) {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            loadPlugins(parent);
            loaded = true;
        }
    }

    private void loadFromClassLoader(ClassLoader classLoader, PerformanceTrace timing) {
        var providers = timing.call("service-discovery", () ->
                ServiceLoader.load(JlShellPlugin.class, classLoader).stream().toList());
        for (var provider : providers) {
            var providerTiming = timing.child("plugin-provider", provider.type().getName());
            try {
                JlShellPlugin plugin = providerTiming.call("constructor", provider::get);
                if (plugins.stream().anyMatch(existing -> existing.id().equals(plugin.id()))) {
                    providerTiming.finish("duplicate");
                    continue;
                }
                plugins.add(providerTiming.call("metadata", () -> toDescriptor(plugin)));
                providerTiming.mark("plugin-id-" + plugin.id());
                providerTiming.finish("success");
            } catch (RuntimeException | Error error) { providerTiming.failed(error); throw error; }
        }
    }

    private void loadFromExternalDirs(PerformanceTrace timing) {
        var directories = timing.call("resolve-directories", () -> RuntimePluginDirectories.resolve(userPluginsDir, "plugins"));
        for (Path dir : directories) {
            if (!Files.isDirectory(dir)) continue;
            var jars = timing.call("list-jars", () -> RuntimePluginDirectories.pluginJars(dir));
            for (Path jarPath : jars) {
                var jarTiming = timing.child("plugin-jar", jarPath.getFileName().toString());
                try {
                    jarTiming.call("validate-package", () -> { PluginPackageValidator.validateForLoading(jarPath, PluginScope.SESSION); return null; });
                    URL[] urls = {jarPath.toUri().toURL()};
                    URLClassLoader loader = jarTiming.call("classloader", () ->
                            new URLClassLoader(urls, Thread.currentThread().getContextClassLoader()));
                    externalClassLoaders.add(loader);
                    loadFromClassLoader(loader, jarTiming);
                    jarTiming.finish("success");
                } catch (Exception error) {
                    jarTiming.failed(error);
                    log.warn("Failed to load plugin JAR: {}", jarPath.toAbsolutePath(), error);
                } catch (LinkageError | java.util.ServiceConfigurationError error) {
                    jarTiming.failed(error);
                    log.warn("Cannot load incompatible plugin JAR {}. Rebuild it against the current Swing SDK.", jarPath.toAbsolutePath(), error);
                } catch (Error error) { jarTiming.failed(error); throw error; }
            }
        }
    }

    private void closeExternalClassLoaders() {
        externalClassLoaders.forEach(loader -> {
            try {
                loader.close();
            } catch (java.io.IOException e) {
                log.debug("Failed to close external plugin class loader", e);
            }
        });
        externalClassLoaders.clear();
    }

    public List<PluginDescriptor> getAvailablePlugins() {
        ensureLoaded();
        return plugins.stream().filter(descriptor -> isPluginEnabled(descriptor.id())).toList();
    }

    /** 包含已停用插件，供“已安装”管理页展示。 */
    public List<PluginDescriptor> getInstalledPlugins() {
        ensureLoaded();
        return List.copyOf(plugins);
    }

    public boolean isPluginEnabled(String pluginId) {
        return enablementService.isEnabled(pluginId, PluginScope.SESSION);
    }

    /** 停用会立即关闭所有 Session 中的实例；启用后会重新出现在 Session 插件列表。 */
    public void setPluginEnabled(String pluginId, boolean enabled) {
        if (!enabled) deactivatePlugin(pluginId);
        enablementService.setEnabled(pluginId, PluginScope.SESSION, enabled);
        catalogRevision.set(catalogRevision.get() + 1);
    }

    /** 每次重新扫描插件目录后递增，供所有已打开的 Session 页面刷新插件列表。 */
    public ObservableValue<Long> catalogRevisionProperty() {
        return catalogRevision;
    }

    public MutableValue<String> themeNameProperty() {
        return themeName;
    }

    public MutableValue<Locale> localeProperty() {
        return locale;
    }

    public void setThemeName(String name) {
        themeName.set(name);
        notifyThemeChanged(name);
    }

    public void setLocale(Locale loc) {
        locale.set(loc);
        notifyLocaleChanged(loc);
    }

    public void activatePlugin(String pluginId, PluginContext context) {
        activatePlugin(pluginId, context, null);
    }

    public void activatePlugin(String pluginId, PluginContext context, PerformanceTrace parent) {
        ensureLoaded(parent);
        if (!isPluginEnabled(pluginId)) return;
        plugins.stream()
                .filter(d -> d.id().equals(pluginId))
                .findFirst()
                .ifPresent(descriptor -> activateInstance(descriptor.instance(), context, parent));
    }

    /**
     * 经 per-session 路径激活一个已构造的插件实例。供测试 + host 已持有 descriptor 时使用。
     * 若 context 是 DefaultPluginContext，按其 sessionId 路由；否则落到 __global__ 桶。
     */
    public void activateInstance(JlShellPlugin plugin, PluginContext context) {
        activateInstance(plugin, context, null);
    }

    private void activateInstance(JlShellPlugin plugin, PluginContext context, PerformanceTrace parent) {
        var timing = parent == null ? PerformanceTrace.start("plugin-activate", plugin.id())
                : parent.child("plugin-activate", plugin.id());
        try {
            timing.run("ensure-catalog", () -> ensureLoaded(timing));
            if (!isPluginEnabled(plugin.id())) { timing.finish("disabled"); return; }
            String sid = (context instanceof DefaultPluginContext dpc) ? dpc.sessionId() : null;
            PluginAccessDecision decision = timing.call("access-policy", () -> accessController.evaluate(new PluginAccessRequest(
                    PluginOperation.ACTIVATE, PluginScope.SESSION, sid, plugin.id(), null)));
            if (decision.effect() == PluginAccessDecision.Effect.DENY) {
                log.info("Activation denied for session plugin {}: {}", plugin.id(), decision.reason());
                timing.finish("denied");
                discardContext(sid, plugin.id(), context);
                if (context instanceof DefaultPluginContext defaultContext) {
                    defaultContext.disposeBindings();
                }
                return;
            }
            SessionPluginSet set = activeBySession.computeIfAbsent(
                    sid == null ? GLOBAL_KEY : sid, SessionPluginSet::new);
            set.plugins.put(plugin.id(), plugin);
            set.contexts.put(plugin.id(), context);
            timing.run("runtime-services", () -> attachRuntimeServices(sid, plugin.id(), context));
            try {
                if (context.host() instanceof ScopedHostExtensions extensions)
                    extensions.pluginName(plugin.displayName(java.util.Locale.getDefault()));
                timing.run("plugin-code", () -> plugin.activate(context));
                log.debug("Activated plugin {} in session {}", plugin.id(), sid);
            } catch (RuntimeException | Error error) {
                set.plugins.remove(plugin.id(), plugin);
                set.contexts.remove(plugin.id(), context);
                set.registry.clearForPlugin(plugin.id());
                disposeContext(context);
                if (set.plugins.isEmpty() && set.contexts.isEmpty()) {
                    activeBySession.remove(sid == null ? GLOBAL_KEY : sid, set);
                }
                throw error;
            }
            timing.finish("success");
        } catch (RuntimeException | Error error) { timing.failed(error); throw error; }
    }

    /** 供 CapabilityBus 用：按 sessionId 取该会话的 registry。sessionId 为 null 取全局桶。 */
    public CapabilityRegistryImpl registryFor(String sessionId) {
        if (sessionId == null) {
            return activeBySession.computeIfAbsent(GLOBAL_KEY, SessionPluginSet::new).registry;
        }
        SessionPluginSet set = activeBySession.get(sessionId);
        return set != null ? set.registry : EMPTY_TRANSIENT;
    }

    /**
     * 确保某 session 的桶存在并返回其 registry（host 构建 DefaultPluginContext 前调用）。
     * 与 {@link #registryFor(String)} 的区别：后者对未知 sessionId 返回只读空哨兵，
     * 仅供 CapabilityBus 做只读查找；本方法始终创建并返回真实桶的 registry，
     * 供 host 在新建插件上下文时拿到与桶一致、可写入的 registry。
     */
    public CapabilityRegistryImpl registryForSession(String sessionId) {
        return activeBySession.computeIfAbsent(
                (sessionId == null) ? GLOBAL_KEY : sessionId, SessionPluginSet::new).registry;
    }

    public CapabilityRegistryImpl globalRegistry() { return registryFor(null); }

    /** 判断指定插件是否已在某个 session（null 为全局）激活。 */
    public boolean isPluginActive(String sessionId, String pluginId) {
        SessionPluginSet set = activeBySession.get((sessionId == null) ? GLOBAL_KEY : sessionId);
        return set != null && set.plugins.containsKey(pluginId);
    }

    /** 供 CapabilityBus 构造 CapabilityContext 时取插件的 PluginContext。 */
    public PluginContext contextFor(String sessionId, String pluginId) {
        SessionPluginSet set = activeBySession.get((sessionId == null) ? GLOBAL_KEY : sessionId);
        return set == null ? null : set.contexts.get(pluginId);
    }

    /** 供 host 在自建 context 后挂到某 session 桶（激活由 host 完成）。 */
    public void adoptContext(String sessionId, String pluginId, PluginContext ctx) {
        SessionPluginSet set = activeBySession.computeIfAbsent(
                (sessionId == null) ? GLOBAL_KEY : sessionId, SessionPluginSet::new);
        set.contexts.put(pluginId, ctx);
        attachRuntimeServices(sessionId, pluginId, ctx);
    }

    private void discardContext(String sessionId, String pluginId, PluginContext expected) {
        String key = sessionId == null ? GLOBAL_KEY : sessionId;
        SessionPluginSet set = activeBySession.get(key);
        if (set == null) return;
        set.contexts.remove(pluginId, expected);
        if (set.plugins.isEmpty() && set.contexts.isEmpty()) {
            activeBySession.remove(key, set);
        }
    }

    /** 释放宿主预先挂载、但生命周期由其他管理器负责的上下文。 */
    public void releaseContext(String sessionId, String pluginId, PluginContext expected) {
        discardContext(sessionId, pluginId, expected);
    }

    public PluginAccessController accessController() {
        return accessController;
    }

    public void setSecureStorageFactory(Function<String, SecureStorage> secureStorageFactory) {
        this.secureStorageFactory = secureStorageFactory;
    }

    private void attachRuntimeServices(String sessionId, String pluginId, PluginContext context) {
        if (context instanceof DefaultPluginContext defaultContext) {
            defaultContext.attachFonts(fontsForContext());
            String ownerId = (sessionId == null ? GLOBAL_KEY : sessionId) + "/" + pluginId;
            defaultContext.attachRuntimeServices(
                    PluginRuntimeServices.hostEvents(ownerId),
                    accessController,
                    secureStorageFactory == null ? null : secureStorageFactory.apply(pluginId));
        }
    }

    /** 按会话停用单个插件。 */
    public void deactivatePlugin(String sessionId, String pluginId) {
        String key = (sessionId == null) ? GLOBAL_KEY : sessionId;
        SessionPluginSet set = activeBySession.get(key);
        if (set == null) return;
        JlShellPlugin plugin = set.plugins.remove(pluginId);
        PluginContext context = set.contexts.remove(pluginId);
        set.registry.clearForPlugin(pluginId);
        disposeContext(context);
        if (plugin != null) {
            PluginView view = plugin.view();
            if (view != null) view.onSessionClosed();
            plugin.deactivate();
            log.debug("Deactivated plugin {} in session {}", pluginId, sessionId);
        }
        // 桶空了就回收；2-arg remove 仅在值仍为 set 时移除，避免误删他线程重建的桶。
        if (set.plugins.isEmpty()) {
            activeBySession.remove(key, set);
        }
    }

    /** 旧接口：跨所有会话停用某个插件。签名保持不变以兼容现有 host 调用点。 */
    public void deactivatePlugin(String pluginId) {
        activeBySession.forEach((key, set) -> {
            JlShellPlugin plugin = set.plugins.remove(pluginId);
            PluginContext context = set.contexts.remove(pluginId);
            set.registry.clearForPlugin(pluginId);
            disposeContext(context);
            if (plugin != null) {
                PluginView view = plugin.view();
                if (view != null) view.onSessionClosed();
                plugin.deactivate();
            }
            // 桶空了就回收；2-arg remove 仅在值仍为 set 时移除，避免误删他线程重建的桶。
            if (set.plugins.isEmpty()) {
                activeBySession.remove(key, set);
            }
        });
    }

    /** 停用并清理一个 session 中的所有插件（包括 API 静默激活的插件）。 */
    public void deactivateSession(String sessionId) {
        String key = (sessionId == null) ? GLOBAL_KEY : sessionId;
        SessionPluginSet set = activeBySession.remove(key);
        if (set == null) return;
        set.plugins.values().forEach(plugin -> {
            disposeContext(set.contexts.remove(plugin.id()));
            PluginView view = plugin.view();
            if (view != null) view.onSessionClosed();
            plugin.deactivate();
        });
        set.plugins.clear();
        // A context may have been adopted before activation was cancelled or disabled.
        set.contexts.values().forEach(PluginManager::disposeContext);
        set.contexts.clear();
        set.registry.clear();
        log.debug("Deactivated all plugins in session {}", sessionId);
    }

    public void deactivateAll() {
        activeBySession.values().forEach(set -> {
            set.plugins.values().forEach(p -> {
                disposeContext(set.contexts.remove(p.id()));
                PluginView view = p.view();
                if (view != null) view.onSessionClosed();
                p.deactivate();
            });
            set.plugins.clear();
            set.contexts.values().forEach(PluginManager::disposeContext);
            set.contexts.clear();
            set.registry.clear();
        });
        activeBySession.clear();
    }

    private static void disposeContext(PluginContext context) {
        if (context instanceof DefaultPluginContext defaultContext) {
            // 插件被卸载、升级或会话关闭时，不保留已经失效的插件页面。
            try {
                defaultContext.closeTab();
            } catch (RuntimeException e) {
                log.warn("Failed to close plugin tab while disposing context", e);
            } finally {
                defaultContext.disposeBindings();
            }
        }
    }

    private void notifyThemeChanged(String themeName) {
        activeBySession.values().stream()
                .flatMap(s -> s.plugins.values().stream())
                .forEach(p -> {
                    PluginView view = p.view();
                    if (view != null) view.onThemeChanged(themeName);
                });
    }

    private void notifyLocaleChanged(Locale locale) {
        activeBySession.values().stream()
                .flatMap(s -> s.plugins.values().stream())
                .forEach(p -> {
                    PluginView view = p.view();
                    if (view != null) view.onLocaleChanged(locale);
                });
    }

    private PluginDescriptor toDescriptor(JlShellPlugin plugin) {
        PluginCompatibility.Result compatibility = PluginCompatibility.evaluate(hostVersion,
                plugin.minHostVersionInclusive(),
                plugin.maxHostVersionInclusive());
        return new PluginDescriptor(
                plugin.id(),
                plugin.displayName(),
                plugin.version(),
                plugin.author(),
                plugin.description(),
                plugin.requiresSshSession(),
                plugin.minHostVersionInclusive(),
                plugin.maxHostVersionInclusive(),
                compatibility.status(),
                compatibility.warning(),
                plugin
        );
    }
}
