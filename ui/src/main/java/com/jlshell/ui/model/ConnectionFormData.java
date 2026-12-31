package com.jlshell.ui.model;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.HostKeyVerificationMode;
import com.jlshell.data.entity.AuthenticationType;
import java.util.List;
import java.util.Map;

/**
 * 连接编辑表单模型。
 */
public record ConnectionFormData(
        String id,
        String displayName,
        String host,
        int port,
        String username,
        AuthenticationType authenticationType,
        String password,
        String privateKeyPath,
        String passphrase,
        HostKeyVerificationMode hostKeyVerificationMode,
        String description,
        String defaultRemotePath,
        boolean favorite,
        String projectId,
        ConnectionType connectionType,
        String folderId,
        String vaultEntryId,
        String keyContent,
        List<String> tags,
        String iconKey,
        Map<String, String> options
) {

    public ConnectionFormData {
        authenticationType = authenticationType == null ? AuthenticationType.PASSWORD : authenticationType;
        connectionType = connectionType == null ? ConnectionType.SSH : connectionType;
        if (connectionType != ConnectionType.SSH) {
            authenticationType = AuthenticationType.PASSWORD;
            hostKeyVerificationMode = HostKeyVerificationMode.STRICT;
            password = privateKeyPath = passphrase = "";
            vaultEntryId = keyContent = defaultRemotePath = null;
            if (connectionType == ConnectionType.LOCAL_SHELL || host == null) host = "";
            if (connectionType == ConnectionType.LOCAL_SHELL || connectionType == ConnectionType.SERIAL
                    || connectionType == ConnectionType.WSL) port = 0;
            if (connectionType == ConnectionType.LOCAL_SHELL || connectionType == ConnectionType.SERIAL
                    || connectionType == ConnectionType.TELNET || username == null) username = "";
        }
        if (port <= 0) port = connectionType.defaultPort();
        options = ConnectionOptions.normalize(connectionType, options);
        tags = ConnectionTags.normalize(tags);
        iconKey = iconKey == null ? "" : iconKey.strip();
    }

    public ConnectionFormData(String id, String displayName, String host, int port, String username,
                              AuthenticationType authenticationType, String password, String privateKeyPath,
                              String passphrase, HostKeyVerificationMode hostKeyVerificationMode, String description,
                              String defaultRemotePath, boolean favorite, String projectId, ConnectionType connectionType,
                              String folderId, String vaultEntryId, String keyContent, List<String> tags, String iconKey) {
        this(id, displayName, host, port, username, authenticationType, password, privateKeyPath, passphrase,
                hostKeyVerificationMode, description, defaultRemotePath, favorite, projectId, connectionType,
                folderId, vaultEntryId, keyContent, tags, iconKey, Map.of());
    }

    public ConnectionFormData(String id, String displayName, String host, int port, String username,
                              AuthenticationType authenticationType, String password, String privateKeyPath,
                              String passphrase, HostKeyVerificationMode hostKeyVerificationMode, String description,
                              String defaultRemotePath, boolean favorite, String projectId, ConnectionType connectionType,
                              String folderId, String vaultEntryId, String keyContent, List<String> tags) {
        this(id, displayName, host, port, username, authenticationType, password, privateKeyPath, passphrase,
                hostKeyVerificationMode, description, defaultRemotePath, favorite, projectId, connectionType,
                folderId, vaultEntryId, keyContent, tags, "");
    }

    public ConnectionFormData(String id, String displayName, String host, int port, String username,
                              AuthenticationType authenticationType, String password, String privateKeyPath,
                              String passphrase, HostKeyVerificationMode hostKeyVerificationMode, String description,
                              String defaultRemotePath, boolean favorite, String projectId, ConnectionType connectionType,
                              String folderId, String vaultEntryId, String keyContent) {
        this(id, displayName, host, port, username, authenticationType, password, privateKeyPath, passphrase,
                hostKeyVerificationMode, description, defaultRemotePath, favorite, projectId, connectionType,
                folderId, vaultEntryId, keyContent, List.of());
    }

    public static ConnectionFormData empty(String projectId) {
        return new ConnectionFormData(
                null, "", "", 22, "",
                AuthenticationType.PASSWORD, "", "", "",
                HostKeyVerificationMode.STRICT, "", "", false, projectId,
                ConnectionType.SSH, null, null, null
        );
    }

    public static ConnectionFormData emptyWithFolder(String projectId, String folderId) {
        return new ConnectionFormData(
                null, "", "", 22, "",
                AuthenticationType.PASSWORD, "", "", "",
                HostKeyVerificationMode.STRICT, "", "", false, projectId,
                ConnectionType.SSH, folderId, null, null
        );
    }

    /** 导入用：复制当前表单，替换 folderId（导入时统一放到自动建的文件夹里）。 */
    public ConnectionFormData withFolderId(String newFolderId) {
        return new ConnectionFormData(
                id, displayName, host, port, username, authenticationType,
                password, privateKeyPath, passphrase, hostKeyVerificationMode, description,
                defaultRemotePath, favorite, projectId, connectionType, newFolderId, vaultEntryId, keyContent, tags, iconKey, options
        );
    }
}
