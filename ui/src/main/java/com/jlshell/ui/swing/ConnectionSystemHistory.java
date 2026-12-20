package com.jlshell.ui.swing;

import com.jlshell.core.service.AppSettingsService;
import com.jlshell.ui.model.ConnectionProfile;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Background-only cache. Store the recognised OS, never the monitor's raw report. */
public final class ConnectionSystemHistory {
    private static final String KEY = "ui.connections.systems";
    private final AppSettingsService settings;
    private final Map<String, ConnectionSystem> known = new LinkedHashMap<>();
    private boolean loaded;

    public ConnectionSystemHistory(AppSettingsService settings) { this.settings = settings; }

    private static String key(ConnectionProfile profile) {
        String endpoint = profile.id() + "\n" + profile.host() + "\n" + profile.port();
        return UUID.nameUUIDFromBytes(endpoint.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private void load() {
        if (loaded) return;
        for (String line : settings.get(KEY, "").split(",")) {
            int i = line.indexOf('=');
            if (i != 36) continue;
            try {
                known.put(line.substring(0, i), ConnectionSystem.valueOf(line.substring(i + 1)));
            } catch (IllegalArgumentException ignored) { /* Unknown OS in a newer release. */ }
        }
        loaded = true;
    }

    public synchronized Map<String, ConnectionSystem> lookup(List<ConnectionProfile> profiles) {
        load();
        Map<String, ConnectionSystem> result = new LinkedHashMap<>();
        for (ConnectionProfile profile : profiles) {
            var system = known.get(key(profile));
            if (system != null) result.put(profile.id(), system);
        }
        return Map.copyOf(result);
    }

    public synchronized void remember(ConnectionProfile profile, ConnectionSystem system) {
        if (system == ConnectionSystem.UNKNOWN) return;
        load();
        String endpoint = key(profile);
        if (known.get(endpoint) == system) return;
        known.remove(endpoint);
        known.put(endpoint, system);
        while (known.size() > 512) known.remove(known.keySet().iterator().next());
        var data = new java.util.StringJoiner(",");
        known.forEach((id, os) -> data.add(id + "=" + os.name()));
        settings.set(KEY, data.toString());
    }
}
