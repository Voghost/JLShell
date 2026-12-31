package com.jlshell.ui.view;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.plugin.api.JlShellProgramPlugin;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.jlshell.plugin.api.connection.ConnectionKind;
import com.jlshell.program.plugin.loader.ProgramPluginManager;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.service.I18nService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Discover only active providers. Never persist an executable or route a missing provider to SSH. */
final class ConnectionExtensions {
    private static final Logger LOG = LoggerFactory.getLogger(ConnectionExtensions.class);
    private final ProgramPluginManager manager;
    private final I18nService i18n;

    ConnectionExtensions(ProgramPluginManager manager, I18nService i18n) {
        this.manager = manager;
        this.i18n = i18n;
    }

    record Entry(String provider, ConnectionKind kind) {
        Map<String, String> options() {
            return Map.of("provider", provider, "kind", kind.id());
        }
    }

    List<Entry> entries() {
        if (manager == null) return List.of();
        var entries = new ArrayList<Entry>();
        manager.activePlugins().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(provider -> {
            try {
                var ids = new HashSet<String>();
                for (var kind : List.copyOf(provider.getValue().connectionKinds(i18n.getLocale()))) {
                    if (ids.add(kind.id())) entries.add(new Entry(provider.getKey(), kind));
                }
            } catch (RuntimeException | LinkageError ex) {
                LOG.warn("Cannot read connection types for {}", provider.getKey(), ex);
            }
        });
        return List.copyOf(entries);
    }

    private JlShellProgramPlugin resolve(String provider, ConnectionEndpoint endpoint) {
        var plugin = manager == null ? null : manager.activePlugins().get(provider);
        if (plugin == null || plugin.connectionKinds(i18n.getLocale()).stream()
                .noneMatch(kind -> kind.id().equals(endpoint.kind()))) {
            throw new IllegalStateException(i18n.get("connection.extension.missing", provider));
        }
        plugin.validateConnection(endpoint, i18n.getLocale());
        return plugin;
    }

    void validate(Entry entry, String target, int port, String username) {
        resolve(entry.provider(), new ConnectionEndpoint(entry.kind().id(), target, port, username));
    }

    JComponent open(ConnectionProfile profile) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Create connection views on the EDT");
        if (profile.connectionType() != ConnectionType.EXTENSION) throw new IllegalArgumentException();
        var endpoint = new ConnectionEndpoint(profile.options().getOrDefault("kind", ""),
                profile.host(), profile.port(), profile.username());
        var id = profile.options().getOrDefault("provider", "");
        var provider = resolve(id, endpoint);
        var view = provider.connectionView(endpoint, i18n.getLocale());
        if (!(view instanceof AutoCloseable) || view.getParent() != null) {
            throw new IllegalStateException(i18n.get("connection.extension.missing", id));
        }
        if (manager.activePlugins().get(id) != provider) {
            close(view);
            throw new IllegalStateException(i18n.get("connection.extension.missing", id));
        }
        return view;
    }

    static void close(JComponent view) {
        try {
            ((AutoCloseable) view).close();
        } catch (Exception | LinkageError error) {
            LOG.warn("Closing connection view failed ({})", error.getClass().getSimpleName());
        }
    }
}
