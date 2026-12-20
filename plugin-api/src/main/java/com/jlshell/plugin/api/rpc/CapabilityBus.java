package com.jlshell.plugin.api.rpc;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 能力总线：按 (sessionId, pluginId, capability) 路由调用。
 * plugin↔plugin 与外部 HTTP server 共用同一总线实例。
 */
public interface CapabilityBus {
    /** 可在指定会话中按需激活的插件 ID 和名称。仅列举，不运行插件代码。 */
    default java.util.Map<String, String> dormantPlugins(String sessionId) { return java.util.Map.of(); }

    /** 复用宿主会话插件生命周期，不切换工作区、不开启 HTTP API。 */
    default CompletableFuture<Void> wakePlugin(String sessionId, String pluginId) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Session activation unavailable"));
    }

    CompletableFuture<RpcResponse> invoke(RpcRequest request);
    List<CapabilitySpec> listCapabilities(String sessionId); // null = 仅全局
    default List<Capability> listRegisteredCapabilities(String sessionId) {
        return List.of();
    }
}
