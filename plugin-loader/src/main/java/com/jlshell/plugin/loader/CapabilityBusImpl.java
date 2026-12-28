package com.jlshell.plugin.loader;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import com.jlshell.plugin.api.PluginContext;
import com.jlshell.plugin.api.PluginScope;
import com.jlshell.plugin.api.SshSessionContext;
import com.jlshell.plugin.api.rpc.Capability;
import com.jlshell.plugin.api.rpc.CapabilityBus;
import com.jlshell.plugin.api.rpc.CapabilityContext;
import com.jlshell.plugin.api.rpc.CapabilitySpec;
import com.jlshell.plugin.api.rpc.RpcError;
import com.jlshell.plugin.api.rpc.RpcRequest;
import com.jlshell.plugin.api.rpc.RpcResponse;
import com.jlshell.plugin.api.security.PluginAccessDecision;
import com.jlshell.plugin.api.security.PluginAccessRequest;
import com.jlshell.plugin.api.security.PluginOperation;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;

/**
 * CapabilityBus 实现：按 (sessionId, pluginId, capability) 路由。
 * 依赖 PluginManager 的 per-session registry。
 */
public class CapabilityBusImpl implements CapabilityBus {

    private static final int CODE_METHOD_NOT_FOUND = -32601;
    private static final int CODE_INTERNAL = -32603;
    private static final int CODE_ACCESS_DENIED = -32003;

    private final PluginManager pluginManager;
    private volatile com.jlshell.plugin.api.rpc.SessionPluginActivator activator;

    public void bindActivator(com.jlshell.plugin.api.rpc.SessionPluginActivator activator) {
        this.activator = java.util.Objects.requireNonNull(activator);
    }

    @Override public java.util.Map<String, String> dormantPlugins(String sessionId) {
        if (sessionId == null || sessionId.isBlank() || activator == null) return java.util.Map.of();
        var result = new java.util.LinkedHashMap<String, String>();
        for (var plugin : pluginManager.getAvailablePlugins()) {
            if (pluginManager.isPluginActive(sessionId, plugin.id())) continue;
            if (pluginManager.accessController().evaluate(new PluginAccessRequest(PluginOperation.ACTIVATE,
                    PluginScope.SESSION, sessionId, plugin.id(), null)).effect() == PluginAccessDecision.Effect.DENY) continue;
            result.put(plugin.id(), java.util.Objects.requireNonNullElse(plugin.displayName(), plugin.id()));
        }
        return java.util.Map.copyOf(result);
    }

    @Override public CompletableFuture<Void> wakePlugin(String sessionId, String pluginId) {
        if (pluginId == null || !dormantPlugins(sessionId).containsKey(pluginId))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Plugin unavailable"));
        return activator.activate(sessionId, pluginId).thenRun(() -> {
            if (!pluginManager.isPluginActive(sessionId, pluginId))
                throw new IllegalStateException("Plugin activation failed");
        });
    }

    public CapabilityBusImpl(PluginManager pluginManager) {
        this.pluginManager = pluginManager;
    }

    @Override
    public CompletableFuture<RpcResponse> invoke(RpcRequest req) {
        if (req.pluginId() == null || req.capability() == null) {
            return CompletableFuture.completedFuture(
                    RpcResponse.error(RpcError.of(CODE_METHOD_NOT_FOUND, "pluginId and capability required")));
        }
        PluginScope scope = req.sessionId() == null ? PluginScope.PROGRAM : PluginScope.SESSION;
        PluginAccessDecision decision = pluginManager.accessController().evaluate(new PluginAccessRequest(
                PluginOperation.INVOKE_CAPABILITY,
                scope,
                req.sessionId(),
                req.pluginId(),
                req.capability()));
        if (decision.effect() == PluginAccessDecision.Effect.DENY) {
            return CompletableFuture.completedFuture(RpcResponse.error(
                    RpcError.of(CODE_ACCESS_DENIED, decision.reason())));
        }
        CapabilityRegistryImpl reg = pluginManager.registryFor(req.sessionId());
        Capability cap = reg.resolve(req.pluginId(), req.capability()).orElse(null);
        if (cap == null) {
            return CompletableFuture.completedFuture(RpcResponse.error(
                    RpcError.of(CODE_METHOD_NOT_FOUND,
                            "capability not found: " + req.pluginId() + "/" + req.capability())));
        }
        // 找到该插件的 PluginContext 以构造 CapabilityContext
        PluginContext pluginCtx = pluginManager.contextFor(req.sessionId(), req.pluginId());
        Optional<SshSessionContext> ssh = (pluginCtx instanceof DefaultPluginContext dpc)
                ? dpc.sshSession() : Optional.empty();
        CapabilityContext capCtx = new CapabilityContextImpl(req.sessionId(), ssh, pluginCtx);
        JsonElement args = req.args() == null ? JsonNull.INSTANCE : req.args();
        try {
            var operation = cap.handler().invoke(args, capCtx);
            var reply = operation
                    .thenApply(RpcResponse::ok)
                    .exceptionally(t -> RpcResponse.error(
                            RpcError.of(CODE_INTERNAL,
                                    rootMessage(t))));
            // Cancelling a dependent future does not cancel its upstream handler.
            // Let the provider dismiss pending approvals or stop a running query.
            reply.whenComplete((ignored, failure) -> {
                if (reply.isCancelled()) operation.cancel(true);
            });
            return reply;
        } catch (Exception e) {
            return CompletableFuture.completedFuture(RpcResponse.error(
                    RpcError.of(CODE_INTERNAL,
                            rootMessage(e))));
        }
    }

    /** 取根因的 message：CompletableFuture 异常路径会把真实异常包成 CompletionException，需解包。 */
    private static String rootMessage(Throwable t) {
        Throwable cause = t;
        while ((cause instanceof java.util.concurrent.CompletionException
                || cause instanceof java.util.concurrent.ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        String msg = cause.getMessage();
        return msg == null ? cause.getClass().getSimpleName() : msg;
    }

    @Override
    public List<CapabilitySpec> listCapabilities(String sessionId) {
        return listRegisteredCapabilities(sessionId).stream().map(Capability::spec).toList();
    }

    @Override
    public List<Capability> listRegisteredCapabilities(String sessionId) {
        PluginScope scope = sessionId == null ? PluginScope.PROGRAM : PluginScope.SESSION;
        return pluginManager.registryFor(sessionId).capabilities().stream()
                .filter(capability -> pluginManager.accessController().evaluate(new PluginAccessRequest(
                        PluginOperation.LIST_CAPABILITY,
                        scope,
                        sessionId,
                        capability.pluginId(),
                        capability.spec().name())).effect() != PluginAccessDecision.Effect.DENY)
                .toList();
    }
}
