package com.jlshell.data;

import com.jlshell.data.config.DatabaseFactory;
import com.jlshell.data.dao.ConnectionDao;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConnectionTagsMigrationTest {
    @Test void upgradesOldProfilesAndKeepsTagsWhenVaultRebuildsTheTable() {
        try (var database = DatabaseFactory.createDataSource("jdbc:sqlite::memory:")) {
            var jdbi = DatabaseFactory.createJdbi(database);
            DatabaseFactory.initSchema(jdbi);
            jdbi.useHandle(h -> {
                h.execute("ALTER TABLE connections DROP COLUMN tags");
                h.execute("ALTER TABLE connections DROP COLUMN icon_key");
                h.execute("INSERT INTO connections(id,display_name,created_at,updated_at) VALUES ('id','server',0,0)");
            });

            DatabaseFactory.initSchema(jdbi);
            var dao = jdbi.onDemand(ConnectionDao.class);
            var profile = dao.findById("id").orElseThrow();
            assertEquals("server", profile.getDisplayName());
            assertEquals("", profile.getTags());
            assertEquals("", profile.getIconKey());
            jdbi.useHandle(h -> h.execute("UPDATE connections SET tags = '生产,DB', icon_key = 'ubuntu' WHERE id = 'id'"));
            DatabaseFactory.migrateVault(jdbi);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            profile = dao.findById("id").orElseThrow();
            assertEquals("生产,DB", profile.getTags());
            assertEquals("ubuntu", profile.getIconKey());
            profile.setTags("staging");
            profile.setIconKey("database");
            dao.update(profile);
            assertEquals("staging", dao.findAllOrderByName().getFirst().getTags());
            assertEquals("database", dao.findById("id").orElseThrow().getIconKey());

            // 已有凭据库列的旧数据库不会再重建表，也要能直接升级。
            jdbi.useHandle(h -> h.execute("ALTER TABLE connections DROP COLUMN icon_key"));
            DatabaseFactory.initSchema(jdbi);
            assertEquals("staging", dao.findById("id").orElseThrow().getTags());
            assertEquals("", dao.findById("id").orElseThrow().getIconKey());
        }
    }
}
