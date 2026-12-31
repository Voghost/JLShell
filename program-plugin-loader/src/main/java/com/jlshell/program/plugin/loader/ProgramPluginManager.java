package com.jlshell.program.plugin.loader;

import com.jlshell.core.support.MutableValue;
import com.jlshell.plugin.api.ui.ObservableValue;

import com.jlshell.plugin.loader.PluginJarLoader;
import java.io.IOException;
import com.jlshell.core.support.PerformanceTrace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.jlshell.plugin.api.JlShellProgramPlugin;
import com.jlshell.plugin.api.PluginCompatibility;
import com.jlshell.plugin.api.PluginContext;
import com.jlshell.plugin.api.PluginScope;
import com.jlshell.plugin.api.security.PluginAccessDecision;
import com.jlshell.plugin.api.security.PluginAccessPolicyProvider;
import com.jlshell.plugin.api.security.PluginAccessRequest;
import com.jlshell.plugin.api.security.PluginOperation;
import com.jlshell.plugin.api.rpc.CapabilityBus;
import com.jlshell.plugin.api.storage.SecureStorage;
import com.jlshell.plugin.api.storage.PluginStorage;
import com.jlshell.plugin.loader.CapabilityRegistryImpl;
import com.jlshell.plugin.loader.PluginCapabilityRegistryView;
import com.jlshell.plugin.loader.PluginEnablementService;
import com.jlshell.plugin.loader.PluginManager;
import com.jlshell.plugin.loader.PluginRuntimeServices;
import com.jlshell.plugin.loader.RuntimePluginDirectories;
import com.jlshell.program.api.ProgramApiContext;
import com.jlshell.program.api.ProgramApiProvider;
import com.jlshell.program.api.AccountSessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ProgramPluginManager {

    private static final Logger log = LoggerFactory.getLogger(ProgramPluginManager.class);
    private static final String DEFAULT_HOST_VERSION = "0.1.0";

    private final String userPluginsDir;
    private final String hostVersion;
    private final CapabilityRegistryImpl globalRegistry;
    private final CapabilityBus capabilityBus;
    private final PluginManager pluginManager;
    private final PluginEnablementService enablementService;
    private final Function<String, PluginStorage> storageFactory;
    private final Function<String, SecureStorage> secureStorageFactory;
    private final ProjectIntegrationRegistry projectIntegrationRegistry;
    private final ProgramSessionIntegrationRegistry sessionIntegrationRegistry;
    private final ProgramConnectionIntegrationRegistry connectionIntegrationRegistry;
    private final DefaultProgramPluginContext.Callbacks callbacks;
    private final ProgramApiContext programApiContext;
    private final AccountSessionService accountSessionService;
    private final List<ProgramPluginDescriptor> plugins = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Map<String, PluginJarLoader> loaders = new java.util.HashMap<>();
    private final List<java.util.function.Consumer<String>> changes = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Map<String, JlShellProgramPlugin> active = new ConcurrentHashMap<>();
    private final java.util.Set<JlShellProgramPlugin> trustedPolicyPlugins =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile boolean loaded;

    private final MutableValue<String> themeName = new MutableValue<>("dark");
    private final MutableValue<Locale> locale = new MutableValue<>(Locale.getDefault());

    public ProgramPluginManager(String userPluginsDir, String hostVersion,
                                PluginManager pluginManager,
                                CapabilityRegistryImpl globalRegistry,
                                CapabilityBus capabilityBus,
                                Function<String, PluginStorage> storageFactory,
                                DefaultProgramPluginContext.Callbacks callbacks) {
        this(userPluginsDir, hostVersion, pluginManager, globalRegistry, capabilityBus, storageFactory, callbacks, null);
    }

    public ProgramPluginManager(String userPluginsDir, String hostVersion,
                                PluginManager pluginManager,
                                CapabilityRegistryImpl globalRegistry,
                                CapabilityBus capabilityBus,
                                Function<String, PluginStorage> storageFactory,
                                DefaultProgramPluginContext.Callbacks callbacks,
                                ProgramApiContext programApiContext) {
        this(userPluginsDir, hostVersion, pluginManager, globalRegistry, capabilityBus, storageFactory,
                callbacks, programApiContext, new PluginEnablementService());
    }

    public ProgramPluginManager(String userPluginsDir, String hostVersion,
                                PluginManager pluginManager,
                                CapabilityRegistryImpl globalRegistry,
                                CapabilityBus capabilityBus,
                                Function<String, PluginStorage> storageFactory,
                                DefaultProgramPluginContext.Callbacks callbacks,
                                ProgramApiContext programApiContext,
                                PluginEnablementService enablementService) {
        this(userPluginsDir, hostVersion, pluginManager, globalRegistry, capabilityBus,
                storageFactory, null, callbacks, programApiContext, enablementService,
                ProjectIntegrationRegistry.shared());
    }

    public ProgramPluginManager(String userPluginsDir, String hostVersion,
                                PluginManager pluginManager,
                                CapabilityRegistryImpl globalRegistry,
                                CapabilityBus capabilityBus,
                                Function<String, PluginStorage> storageFactory,
                                Function<String, SecureStorage> secureStorageFactory,
                                DefaultProgramPluginContext.Callbacks callbacks,
                                ProjectIntegrationRegistry projectIntegrationRegistry) {
        this(userPluginsDir, hostVersion, pluginManager, globalRegistry, capabilityBus,
                storageFactory, secureStorageFactory, callbacks, null,
                new PluginEnablementService(), projectIntegrationRegistry, AccountSessionService.unavailable());
    }

    public ProgramPluginManager(String userPluginsDir, String hostVersion,
                                PluginManager pluginManager,
                                CapabilityRegistryImpl globalRegistry,
                                CapabilityBus capabilityBus,
                                Function<String, PluginStorage> storageFactory,
                                Function<String, SecureStorage> secureStorageFactory,
                                DefaultProgramPluginContext.Callbacks callbacks,
                                ProgramApiContext programApiContext,
                                PluginEnablementService enablementService,
                                ProjectIntegrationRegistry projectIntegrationRegistry) {
        this(userPluginsDir, hostVersion, pluginManager, globalRegistry, capabilityBus, storageFactory,
                secureStorageFactory, callbacks, programApiContext, enablementService,
                projectIntegrationRegistry, AccountSessionService.unavailable());
    }

    public ProgramPluginManager(String userPluginsDir, String hostVersion,
                                PluginManager pluginManager,
                                CapabilityRegistryImpl globalRegistry,
                                CapabilityBus capabilityBus,
                                Function<String, PluginStorage> storageFactory,
                                Function<String, SecureStorage> secureStorageFactory,
                                DefaultProgramPluginContext.Callbacks callbacks,
                                ProgramApiContext programApiContext,
                                PluginEnablementService enablementService,
                                ProjectIntegrationRegistry projectIntegrationRegistry,
                                AccountSessionService accountSessionService) {
        this.userPluginsDir = userPluginsDir;
        this.hostVersion = hostVersion == null || hostVersion.isBlank() ? DEFAULT_HOST_VERSION : hostVersion;
        this.pluginManager = pluginManager;
        this.enablementService = enablementService == null ? new PluginEnablementService() : enablementService;
        this.globalRegistry = globalRegistry;
        this.capabilityBus = capabilityBus;
        this.storageFactory = storageFactory;
        this.secureStorageFactory = secureStorageFactory;
        this.callbacks = callbacks;
        this.programApiContext = programApiContext;
        this.accountSessionService = accountSessionService == null
                ? AccountSessionService.unavailable() : accountSessionService;
        this.projectIntegrationRegistry = projectIntegrationRegistry == null
                ? ProjectIntegrationRegistry.shared() : projectIntegrationRegistry;
        this.sessionIntegrationRegistry = new ProgramSessionIntegrationRegistry(pluginManager);
        this.connectionIntegrationRegistry = new ProgramConnectionIntegrationRegistry();
    }

    public void ensureLoaded() { ensureLoaded(null); }

    public void ensureLoaded(PerformanceTrace parent) {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            loadPlugins(parent);
            activateAll(parent);
            loaded = true;
        }
    }

    public void loadPlugins() { loadPlugins(null); }

    private void loadPlugins(PerformanceTrace parent) {
        var timing = parent == null ? PerformanceTrace.start("plugin-scan", "program")
                : parent.child("plugin-scan", "program");
        try {
            closeLoaders();
            plugins.clear();
            trustedPolicyPlugins.clear();
            loadFromClassLoader(ProgramPluginManager.class.getClassLoader(), true, timing);
            loadFromExternalDirs(timing);
            log.info("Loaded {} program plugin(s)", plugins.size());
            timing.finish("success");
        } catch (RuntimeException | Error error) { timing.failed(error); throw error; }
    }

    /** Full catalog rescan. Store updates use replaceExternal to preserve unrelated plugins. */
    public synchronized void reloadPlugins() {
        deactivateAll();
        loaded = false;
        ensureLoaded();
    }

    private void loadFromClassLoader(ClassLoader classLoader, boolean trustedSource, PerformanceTrace timing) {
        var providers = timing.call("service-discovery", () ->
                ServiceLoader.load(JlShellProgramPlugin.class, classLoader).stream().toList());
        for (var provider : providers) {
            var providerTiming = timing.child("program-plugin-provider", provider.type().getName());
            try {
                var plugin = providerTiming.call("constructor", provider::get);
                plugins.add(providerTiming.call("metadata-and-context", () -> toDescriptor(plugin)));
                if (trustedSource && plugin.accessPolicyProvider() != null) trustedPolicyPlugins.add(plugin);
                providerTiming.mark("plugin-id-" + plugin.id());
                providerTiming.finish("success");
            } catch (RuntimeException | Error error) { providerTiming.failed(error); throw error; }
        }
    }

    private void loadFromExternalDirs(PerformanceTrace timing) {
        var directories = timing.call("resolve-directories", () -> RuntimePluginDirectories.resolve(userPluginsDir, "program-plugins"));
        for (Path dir : directories) {
            if (!Files.isDirectory(dir)) continue;
            var jars = timing.call("list-jars", () -> RuntimePluginDirectories.pluginJars(dir));
            for (Path jarPath : jars) {
                var jarTiming = timing.child("program-plugin-jar", jarPath.getFileName().toString());
                try {
                    var loader = PluginJarLoader.open(jarPath, PluginScope.PROGRAM, ProgramPluginManager.class.getClassLoader());
                    try {
                        var plugin = externalProvider(loader);
                        if (plugins.stream().noneMatch(p -> p.id().equals(plugin.id()))) {
                            plugins.add(toDescriptor(plugin));
                            loaders.put(plugin.id(), loader);
                        }
                    } finally {
                        if (!loaders.containsValue(loader)) release(loader);
                    }
                    jarTiming.finish("success");
                } catch (Exception error) {
                    jarTiming.failed(error);
                    log.warn("Failed to load program plugin JAR: {}", jarPath.getFileName(), error);
                } catch (LinkageError | java.util.ServiceConfigurationError error) {
                    jarTiming.failed(error);
                    log.warn("Cannot load incompatible plugin JAR {}. Rebuild it against the current Swing SDK.", jarPath.getFileName(), error);
                } catch (Error error) { jarTiming.failed(error); throw error; }
            }
        }
    }

    private static JlShellProgramPlugin externalProvider(PluginJarLoader loader) {
        return ServiceLoader.load(JlShellProgramPlugin.class, loader).stream()
                .filter(provider -> provider.type().getClassLoader() == loader)
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing external Program provider")).get();
    }

    private static void release(PluginJarLoader loader) {
        if (loader == null) return;
        try { loader.close(); }
        catch (IOException ex) { log.warn("Cannot clean up plugin runtime copy", ex); }
    }

    private void closeLoaders() {
        loaders.values().forEach(ProgramPluginManager::release);
        loaders.clear();
    }

    public synchronized void shutdown() {
        try { deactivateAll(); }
        finally { closeLoaders(); }
    }

    public com.jlshell.plugin.api.lifecycle.Registration onReplacement(java.util.function.Consumer<String> listener) {
        changes.add(listener);
        return () -> changes.remove(listener);
    }

    private final List<Runnable> restartRequests = new java.util.concurrent.CopyOnWriteArrayList<>();

    public com.jlshell.plugin.api.lifecycle.Registration onRestartRequired(Runnable listener) {
        restartRequests.add(listener);
        return () -> restartRequests.remove(listener);
    }

    /** Called after the installer has removed the external artifact. */
    public synchronized void removeExternal(String id) {
        ensureLoaded();
        var old = plugins.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        if (old == null) return;
        if (!loaders.containsKey(id)) throw new IllegalStateException("Cannot remove a built-in plugin");
        try {
            if (active.containsKey(id)) deactivatePlugin(id);
            else disposeDescriptorContext(old);
        } catch (RuntimeException | LinkageError failure) {
            log.warn("Incomplete plugin shutdown {}", id, failure);
            restartRequests.forEach(Runnable::run);
        } finally {
            plugins.remove(old);
            release(loaders.remove(id));
            notifyReplacement(id);
        }
    }

    /** Called off the EDT inside the installer transaction. Only replace the affected external provider. */
    public synchronized void replaceExternal(String id, String version, Path jar) {
        ensureLoaded();
        var old = plugins.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        if (old != null && !loaders.containsKey(id)) throw new IllegalStateException("Cannot replace a built-in plugin");
        PluginJarLoader loader = null;
        try {
            loader = PluginJarLoader.open(jar, PluginScope.PROGRAM, ProgramPluginManager.class.getClassLoader());
            var plugin = externalProvider(loader);
            if (!id.equals(plugin.id()) || !version.equals(plugin.version())
                    || PluginCompatibility.evaluate(hostVersion, plugin.minHostVersionInclusive(),
                    plugin.maxHostVersionInclusive()).status() == com.jlshell.plugin.api.PluginCompatibilityStatus.INCOMPATIBLE)
                throw new IllegalStateException("Incompatible Program plugin: " + id);
            boolean wasActive = active.containsKey(id);
            boolean enabled = isPluginEnabled(id);
            try {
                if (wasActive) deactivatePlugin(id);
                else if (old != null) disposeDescriptorContext(old);
                var next = toDescriptor(plugin);
                if (enabled) {
                    activateDescriptor(next, false);
                    if (!active.containsKey(id)) throw new IllegalStateException("Plugin activation failed: " + id);
                }
                if (old == null) plugins.add(next);
                else plugins.set(plugins.indexOf(old), next);
                release(loaders.put(id, loader));
            } catch (RuntimeException | LinkageError | java.util.ServiceConfigurationError failure) {
                if (old != null) {
                    var restored = toDescriptor(old.instance());
                    plugins.set(plugins.indexOf(old), restored);
                    if (wasActive) {
                        activateDescriptor(restored, false);
                        if (!active.containsKey(id)) {
                            notifyReplacement(id);
                            restartRequests.forEach(Runnable::run);
                            throw new IllegalStateException("Cannot reactivate " + id + ". Restart JLShell.", failure);
                        }
                    }
                }
                notifyReplacement(id);
                throw failure;
            }
        } catch (IOException | LinkageError | java.util.ServiceConfigurationError ex) {
            throw new IllegalStateException("Cannot load Program plugin: " + id, ex);
        } finally {
            if (loader != loaders.get(id)) release(loader);
        }
        notifyReplacement(id);
    }

    private void notifyReplacement(String id) {
        for (var listener : changes) {
            try { listener.accept(id); }
            catch (RuntimeException | LinkageError ex) { log.warn("Cannot refresh workbench {}", id, ex); }
        }
    }

    /** Already activated providers only. No lazy disk scan, disabled or policy-denied instances. */
    public Map<String, JlShellProgramPlugin> activePlugins() {
        return Map.copyOf(active);
    }

    public List<ProgramPluginDescriptor> getAvailablePlugins() {
        ensureLoaded();
        return plugins.stream().filter(descriptor -> isPluginEnabled(descriptor.id())).toList();
    }

    /** 包含已停用插件，供插件管理页展示。 */
    public List<ProgramPluginDescriptor> getInstalledPlugins() {
        ensureLoaded();
        return List.copyOf(plugins);
    }

    public boolean isPluginEnabled(String pluginId) {
        return enablementService.isEnabled(pluginId, PluginScope.PROGRAM);
    }

    public synchronized void setPluginEnabled(String pluginId, boolean enabled) {
        if (enabled == isPluginEnabled(pluginId)) return;
        if (enabled) {
            enablementService.setEnabled(pluginId, PluginScope.PROGRAM, true);
            plugins.stream().filter(descriptor -> descriptor.id().equals(pluginId)).findFirst().ifPresent(old -> {
                var descriptor = old;
                if (loaders.containsKey(pluginId)) {
                    // A disabled provider's scoped registrations have already been closed.
                    disposeDescriptorContext(old);
                    descriptor = toDescriptor(old.instance());
                    plugins.set(plugins.indexOf(old), descriptor);
                }
                activateDescriptor(descriptor, trustedPolicyPlugins.contains(descriptor.instance()));
                if (!active.containsKey(pluginId)) {
                    enablementService.setEnabled(pluginId, PluginScope.PROGRAM, false);
                    throw new IllegalStateException("Plugin activation failed: " + pluginId);
                }
            });
        } else {
            deactivatePlugin(pluginId);
            enablementService.setEnabled(pluginId, PluginScope.PROGRAM, false);
        }
        notifyReplacement(pluginId);
    }

    public void activateAll() { activateAll(null); }

    private void activateAll(PerformanceTrace parent) {
        plugins.stream()
                .filter(descriptor -> isPluginEnabled(descriptor.id()))
                .filter(descriptor -> trustedPolicyPlugins.contains(descriptor.instance()))
                .forEach(descriptor -> activateDescriptor(descriptor, true, parent));
        plugins.stream()
                .filter(descriptor -> isPluginEnabled(descriptor.id()))
                .filter(descriptor -> !trustedPolicyPlugins.contains(descriptor.instance()))
                .forEach(descriptor -> activateDescriptor(descriptor, false, parent));
    }

    private void activateDescriptor(ProgramPluginDescriptor descriptor, boolean trustedPolicyProvider) {
        activateDescriptor(descriptor, trustedPolicyProvider, null);
    }

    private void activateDescriptor(ProgramPluginDescriptor descriptor, boolean trustedPolicyProvider, PerformanceTrace parent) {
        if (active.containsKey(descriptor.id())) return;
        boolean pluginActivated = false;
        var timing = parent == null ? PerformanceTrace.start("program-plugin-activate", descriptor.id())
                : parent.child("program-plugin-activate", descriptor.id());
        try {
            if (!trustedPolicyProvider) {
                PluginAccessDecision decision = timing.call("access-policy", () -> pluginManager.accessController().evaluate(new PluginAccessRequest(
                        PluginOperation.ACTIVATE, PluginScope.PROGRAM, null, descriptor.id(), null)));
                if (decision.effect() == PluginAccessDecision.Effect.DENY) {
                    log.info("Activation denied for program plugin {}: {}", descriptor.id(), decision.reason());
                    disposeDescriptorContext(descriptor);
                    timing.finish("denied");
                    return;
                }
            }
            if (descriptor.context() instanceof DefaultProgramPluginContext context && !context.fonts().available()) {
                context.attachFonts(pluginManager.fontsForContext());
            }
            if (descriptor.context() instanceof PluginContext pluginContext) {
                pluginManager.adoptContext(null, descriptor.id(), pluginContext);
            }
            if (descriptor.context().host() instanceof com.jlshell.plugin.loader.ScopedHostExtensions extensions)
                extensions.pluginName(descriptor.instance().displayName(java.util.Locale.getDefault()));
            timing.run("plugin-code", () -> descriptor.instance().activate(descriptor.context()));
            pluginActivated = true;
            if (programApiContext != null && descriptor.instance() instanceof ProgramApiProvider provider) {
                timing.run("program-api-provider", () -> provider.activate(programApiContext));
            }
            if (trustedPolicyProvider) {
                pluginManager.accessController().registerTrusted(
                        descriptor.id(), descriptor.instance().accessPolicyProvider());
            } else if (descriptor.instance().accessPolicyProvider() != null) {
                log.warn("Ignored access policy provider from untrusted plugin {}", descriptor.id());
            }
            active.put(descriptor.id(), descriptor.instance());
            timing.finish("success");
        } catch (Exception | LinkageError | java.util.ServiceConfigurationError e) {
            timing.failed(e);
            active.remove(descriptor.id(), descriptor.instance());
            pluginManager.accessController().unregister(descriptor.id());
            projectIntegrationRegistry.clearForPlugin(descriptor.id());
            connectionIntegrationRegistry.clearForPlugin(descriptor.id());
            globalRegistry.clearForPlugin(descriptor.id());
            if (pluginActivated) {
                try {
                    descriptor.instance().deactivate();
                } catch (RuntimeException cleanupError) {
                    log.warn("Failed to roll back program plugin {}", descriptor.id(), cleanupError);
                }
            }
            disposeDescriptorContext(descriptor);
            log.warn("Failed to activate program plugin {}", descriptor.id(), e);
        } catch (Error error) { timing.failed(error); throw error; }
    }

    private void deactivatePlugin(String pluginId) {
        JlShellProgramPlugin plugin = active.remove(pluginId);
        if (plugin == null) return;
        try {
            if (plugin instanceof ProgramApiProvider provider) provider.deactivate();
            plugin.deactivate();
        } finally {
            pluginManager.accessController().unregister(pluginId);
            projectIntegrationRegistry.clearForPlugin(pluginId);
            connectionIntegrationRegistry.clearForPlugin(pluginId);
            globalRegistry.clearForPlugin(pluginId);
            plugins.stream()
                    .filter(descriptor -> descriptor.id().equals(pluginId))
                    .findFirst()
                    .ifPresent(this::disposeDescriptorContext);
        }
    }

    private void disposeDescriptorContext(ProgramPluginDescriptor descriptor) {
        if (descriptor.context() instanceof DefaultProgramPluginContext context) {
            context.dispose();
            pluginManager.releaseContext(null, descriptor.id(), context);
        }
    }

    public void deactivateAll() {
        List.copyOf(active.keySet()).forEach(this::deactivatePlugin);
    }

    public MutableValue<String> themeNameProperty() {
        return themeName;
    }

    public MutableValue<Locale> localeProperty() {
        return locale;
    }

    public ProgramSessionIntegrationRegistry sessionIntegrationRegistry() {
        return sessionIntegrationRegistry;
    }

    /** Program 插件注册的连接前本地回环路由。 */
    public ProgramConnectionIntegrationRegistry connectionIntegrationRegistry() {
        return connectionIntegrationRegistry;
    }

    public void setThemeName(String name) {
        themeName.set(name);
        plugins.forEach(d -> {
            if (d.context() instanceof DefaultProgramPluginContext ctx) {
                ctx.setThemeName(name);
            }
        });
    }

    public void setLocale(Locale loc) {
        locale.set(loc);
        plugins.forEach(d -> {
            if (d.context() instanceof DefaultProgramPluginContext ctx) {
                ctx.setLocale(loc);
            }
        });
    }

    private ProgramPluginDescriptor toDescriptor(JlShellProgramPlugin plugin) {
        PluginCompatibility.Result compatibility = PluginCompatibility.evaluate(hostVersion,
                plugin.minHostVersionInclusive(),
                plugin.maxHostVersionInclusive());
        DefaultProgramPluginContext ctx = new DefaultProgramPluginContext(
                plugin.id(),
                new PluginCapabilityRegistryView(globalRegistry, plugin.id()),
                capabilityBus,
                storageFactory == null ? null : storageFactory.apply(plugin.id()),
                secureStorageFactory == null ? SecureStorage.unavailable() : secureStorageFactory.apply(plugin.id()),
                projectIntegrationRegistry.scoped(plugin.id()),
                PluginRuntimeServices.hostEvents("program/" + plugin.id()),
                sessionIntegrationRegistry.scoped(plugin.id()),
                connectionIntegrationRegistry.scoped(plugin.id()),
                pluginManager.accessController(),
                accountSessionService,
                callbacks
        );
        ctx.setThemeName(themeName.get());
        ctx.attachFonts(pluginManager.fontsForContext());
        ctx.setLocale(locale.get());
        return new ProgramPluginDescriptor(
                plugin.id(),
                plugin.displayName(),
                plugin.version(),
                plugin.author(),
                plugin.description(),
                plugin.minHostVersionInclusive(),
                plugin.maxHostVersionInclusive(),
                compatibility.status(),
                compatibility.warning(),
                plugin,
                ctx
        );
    }
}
