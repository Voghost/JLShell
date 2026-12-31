package com.jlshell.data.dao;

import java.util.List;
import java.util.Optional;

import com.jlshell.data.entity.ConnectionEntity;
import org.jdbi.v3.sqlobject.config.RegisterBeanMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.customizer.BindBean;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;

/**
 * 连接配置 JDBI DAO。
 */
@RegisterBeanMapper(ConnectionEntity.class)
public interface ConnectionDao {

    @SqlQuery("SELECT * FROM connections ORDER BY display_name ASC")
    List<ConnectionEntity> findAllOrderByName();

    @SqlQuery("SELECT * FROM connections WHERE project_id = :projectId ORDER BY display_name ASC")
    List<ConnectionEntity> findAllByProjectId(@Bind("projectId") String projectId);

    @SqlQuery("SELECT * FROM connections WHERE project_id IS NULL ORDER BY display_name ASC")
    List<ConnectionEntity> findAllWithNoProject();

    @SqlQuery("SELECT * FROM connections WHERE folder_id = :folderId ORDER BY display_name ASC")
    List<ConnectionEntity> findAllByFolderId(@Bind("folderId") String folderId);

    @SqlQuery("SELECT * FROM connections WHERE folder_id IS NULL AND project_id = :projectId ORDER BY display_name ASC")
    List<ConnectionEntity> findAllByProjectIdNoFolder(@Bind("projectId") String projectId);

    @SqlQuery("SELECT * FROM connections WHERE folder_id IS NULL AND project_id IS NULL ORDER BY display_name ASC")
    List<ConnectionEntity> findAllWithNoFolderNoProject();

    @SqlQuery("SELECT * FROM connections WHERE id = :id")
    Optional<ConnectionEntity> findById(@Bind("id") String id);

    @SqlQuery("SELECT * FROM connections WHERE host = :host AND port = :port AND username = :username LIMIT 1")
    Optional<ConnectionEntity> findByHostPortUsername(@Bind("host") String host, @Bind("port") int port, @Bind("username") String username);

    @SqlUpdate("INSERT INTO connections (id, display_name, host, port, username, authentication_type, " +
            "host_key_verification_mode, description, tags, icon_key, default_remote_path, favorite, connection_type, connection_options, " +
            "project_id, folder_id, credential_id, vault_entry_id, created_at, updated_at) " +
            "VALUES (:id, :displayName, :host, :port, :username, :authenticationType, " +
            ":hostKeyVerificationMode, :description, :tags, :iconKey, :defaultRemotePath, :favorite, :connectionType, :connectionOptions, " +
            ":projectId, :folderId, :credentialId, :vaultEntryId, :createdAt, :updatedAt)")
    void insert(@BindBean ConnectionEntity entity);

    @SqlUpdate("UPDATE connections SET display_name=:displayName, host=:host, port=:port, " +
            "username=:username, authentication_type=:authenticationType, " +
            "host_key_verification_mode=:hostKeyVerificationMode, description=:description, tags=:tags, icon_key=:iconKey, " +
            "default_remote_path=:defaultRemotePath, favorite=:favorite, connection_type=:connectionType, " +
            "connection_options=:connectionOptions, " +
            "project_id=:projectId, folder_id=:folderId, credential_id=:credentialId, " +
            "vault_entry_id=:vaultEntryId, updated_at=:updatedAt WHERE id=:id")
    void update(@BindBean ConnectionEntity entity);

    @SqlUpdate("""
            UPDATE connections SET display_name=:newName, updated_at=:updatedAt
            WHERE id=:id AND connection_type='SSH' AND display_name=:oldName
              AND host=:host AND port=:port AND username=:username
            """)
    int renameSshConnection(@Bind("id") String id, @Bind("oldName") String oldName,
                            @Bind("newName") String newName, @Bind("host") String host,
                            @Bind("port") int port, @Bind("username") String username,
                            @Bind("updatedAt") java.time.Instant updatedAt);

    @SqlUpdate("UPDATE connections SET favorite=:favorite, updated_at=:updatedAt WHERE id=:id")
    int updateFavorite(@Bind("id") String id, @Bind("favorite") boolean favorite,
                       @Bind("updatedAt") java.time.Instant updatedAt);

    @SqlUpdate("DELETE FROM connections WHERE id = :id")
    void deleteById(@Bind("id") String id);

    @SqlUpdate("UPDATE connections SET project_id=NULL WHERE project_id=:projectId")
    void clearProjectIdForProject(@Bind("projectId") String projectId);

    @SqlQuery("SELECT display_name FROM connections WHERE folder_id = :folderId ORDER BY display_name ASC")
    List<String> findNamesByFolderId(@Bind("folderId") String folderId);

    @SqlUpdate("UPDATE connections SET folder_id=NULL WHERE folder_id=:folderId")
    void clearFolderIdForFolder(@Bind("folderId") String folderId);

    @SqlUpdate("UPDATE connections SET folder_id=:folderId, updated_at=:updatedAt WHERE id=:connectionId")
    void updateFolderId(@Bind("connectionId") String connectionId,
                        @Bind("folderId") String folderId,
                        @Bind("updatedAt") java.time.Instant updatedAt);

    @SqlUpdate("UPDATE connections SET vault_entry_id=:vaultEntryId, updated_at=:updatedAt WHERE id=:id")
    void updateVaultEntryId(@Bind("id") String id,
                            @Bind("vaultEntryId") String vaultEntryId,
                            @Bind("updatedAt") java.time.Instant updatedAt);

    @SqlQuery("SELECT id FROM connections WHERE vault_entry_id = :vaultEntryId LIMIT 1")
    Optional<String> findIdByVaultEntryId(@Bind("vaultEntryId") String vaultEntryId);

    @SqlQuery("SELECT * FROM connections WHERE favorite = 1 ORDER BY display_name ASC")
    List<ConnectionEntity> findAllFavorites();
}
