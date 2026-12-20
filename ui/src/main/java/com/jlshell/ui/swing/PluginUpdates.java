package com.jlshell.ui.swing;

import com.jlshell.plugin.loader.store.PluginStoreClient;
import com.jlshell.plugin.loader.store.PluginStoreListing;
import com.jlshell.plugin.loader.store.PluginStoreSearch;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Compare only public, host-compatible releases. Private plugin IDs stay on the client. */
final class PluginUpdates {
    private PluginUpdates() {}

    enum State {
        INSTALL("install"), UPDATE("update"), CURRENT("current"), LOCAL_NEWER("localNewer"),
        UNKNOWN("unknownVersion"), LOADING("loading"), CONFLICT("conflict");

        final String key;
        State(String key) { this.key = "plugins.store." + key; }
        boolean actionable() { return this == INSTALL || this == UPDATE; }
    }

    static State compare(String local, String candidate) {
        if (candidate == null || candidate.isBlank()) return State.UNKNOWN;
        if (candidate.equals(local)) return State.CURRENT;
        try {
            if (PluginStoreClient.isNewer(candidate, local)) return State.UPDATE;
            if (PluginStoreClient.isNewer(local, candidate)) return State.LOCAL_NEWER;
            return State.CURRENT;
        } catch (IllegalArgumentException invalid) {
            return State.UNKNOWN;
        }
    }

    static CompletableFuture<Map<String, PluginStoreListing>> catalog(PluginStoreClient client, String host, Locale locale) {
        return load(client, host, locale, 0, new LinkedHashMap<>());
    }

    private static CompletableFuture<Map<String, PluginStoreListing>> load(PluginStoreClient client, String host,
            Locale locale, int index, Map<String, PluginStoreListing> result) {
        try {
            return client.search(new PluginStoreSearch(null, null, host, locale, index, 50, PluginStoreSearch.Sort.UPDATED))
                    .thenCompose(page -> {
                        if (page.number() != index || (page.content().isEmpty() && index + 1 < page.totalPages()))
                            throw new IllegalStateException("Invalid marketplace page");
                        for (var plugin : page.content()) result.put(plugin.pluginId(), plugin);
                        return index + 1 < page.totalPages() ? load(client, host, locale, index + 1, result)
                                : CompletableFuture.completedFuture(result);
                    });
        } catch (RuntimeException invalid) {
            return CompletableFuture.failedFuture(invalid);
        }
    }
}
