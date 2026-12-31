package com.jlshell.ui.model;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.HostKeyVerificationMode;
import com.jlshell.data.entity.AuthenticationType;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 连接列表项模型。
 */
public record ConnectionProfile(
        String id,
        String displayName,
        String host,
        int port,
        String username,
        AuthenticationType authenticationType,
        HostKeyVerificationMode hostKeyVerificationMode,
        String description,
        String defaultRemotePath,
        boolean favorite,
        String projectId,
        ConnectionType connectionType,
        String folderId,
        String vaultEntryId,
        Instant updatedAt,
        List<String> tags,
        String iconKey,
        Map<String, String> options
) {
    public ConnectionProfile {
        connectionType = connectionType == null ? ConnectionType.SSH : connectionType;
        if (connectionType != ConnectionType.SSH) vaultEntryId = null;
        options = ConnectionOptions.normalize(connectionType, options);
        tags = ConnectionTags.normalize(tags);
        iconKey = iconKey == null ? "" : iconKey.strip();
    }

    public ConnectionProfile(String id, String displayName, String host, int port, String username,
                             AuthenticationType authenticationType, HostKeyVerificationMode hostKeyVerificationMode,
                             String description, String defaultRemotePath, boolean favorite, String projectId,
                             ConnectionType connectionType, String folderId, String vaultEntryId, Instant updatedAt,
                             List<String> tags, String iconKey) {
        this(id, displayName, host, port, username, authenticationType, hostKeyVerificationMode,
                description, defaultRemotePath, favorite, projectId, connectionType, folderId, vaultEntryId,
                updatedAt, tags, iconKey, Map.of());
    }

    public ConnectionProfile(String id, String displayName, String host, int port, String username,
                             AuthenticationType authenticationType, HostKeyVerificationMode hostKeyVerificationMode,
                             String description, String defaultRemotePath, boolean favorite, String projectId,
                             ConnectionType connectionType, String folderId, String vaultEntryId, Instant updatedAt,
                             List<String> tags) {
        this(id, displayName, host, port, username, authenticationType, hostKeyVerificationMode,
                description, defaultRemotePath, favorite, projectId, connectionType, folderId, vaultEntryId,
                updatedAt, tags, "");
    }

    public ConnectionProfile(String id, String displayName, String host, int port, String username,
                             AuthenticationType authenticationType, HostKeyVerificationMode hostKeyVerificationMode,
                             String description, String defaultRemotePath, boolean favorite, String projectId,
                             ConnectionType connectionType, String folderId, String vaultEntryId, Instant updatedAt) {
        this(id, displayName, host, port, username, authenticationType, hostKeyVerificationMode,
                description, defaultRemotePath, favorite, projectId, connectionType, folderId, vaultEntryId,
                updatedAt, List.of());
    }

    /** Compatibility constructor for callers that do not carry persistence timestamps. */
    public ConnectionProfile(String id, String displayName, String host, int port, String username,
                             AuthenticationType authenticationType, HostKeyVerificationMode hostKeyVerificationMode,
                             String description, String defaultRemotePath, boolean favorite, String projectId,
                             ConnectionType connectionType, String folderId, String vaultEntryId) {
        this(id, displayName, host, port, username, authenticationType, hostKeyVerificationMode,
                description, defaultRemotePath, favorite, projectId, connectionType, folderId, vaultEntryId,
                Instant.EPOCH);
    }

    public String summary() {
        String endpoint = summary(connectionType.name(), host, port, username);
        if (connectionType == ConnectionType.EXTENSION) {
            return options.getOrDefault("kind", "extension").toUpperCase(Locale.ROOT) + " · " + endpoint;
        }
        return endpoint;
    }

    static String summary(String type, String host, int port, String username) {
        if ("LOCAL_SHELL".equals(type)) return "Local Shell";
        String target = host == null ? "" : host;
        String user = username == null || username.isBlank() ? "" : username;
        if ("WSL".equals(type)) {
            if (target.isBlank()) return user.isEmpty() ? "WSL" : "WSL · " + user;
            return "WSL · " + (user.isEmpty() ? target : user + "@" + target);
        }
        if ("EXTENSION".equals(type) && target.contains("://")) {
            // Status and logs use this summary. Never include URL query parameters or fragments.
            target = target.split("[?#]", 2)[0];
        }
        String endpoint = (user.isEmpty() ? "" : user + "@") + target + (port > 0 ? ":" + port : "");
        if ("TELNET".equals(type)) return "Telnet · " + endpoint;
        if ("RSH".equals(type)) return "Rsh · " + endpoint;
        return endpoint;
    }

    /** Create a form data for duplicating this connection (no id, no password/passphrase). */
    public ConnectionFormData toCopyFormData() {
        return new ConnectionFormData(
                null, displayName, host, port, username,
                authenticationType, "", "", "",
                hostKeyVerificationMode, description, defaultRemotePath,
                false, projectId, connectionType, folderId, vaultEntryId, null, tags, iconKey, options
        );
    }
}
