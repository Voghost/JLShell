package com.jlshell.data;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.data.config.DatabaseFactory;
import com.jlshell.data.dao.ConnectionDao;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConnectionOptionsMigrationTest {
    @Test void upgradesExistingDatabasesBeforeAndAfterVaultMigration() {
        try (var database = DatabaseFactory.createDataSource("jdbc:sqlite::memory:")) {
            var jdbi = DatabaseFactory.createJdbi(database);
            DatabaseFactory.initSchema(jdbi);
            jdbi.useHandle(h -> {
                h.execute("ALTER TABLE connections DROP COLUMN connection_options");
                h.execute("INSERT INTO connections(id,display_name,created_at,updated_at) VALUES ('id','old',0,0)");
            });
            DatabaseFactory.initSchema(jdbi);
            var dao = jdbi.onDemand(ConnectionDao.class);
            var old = dao.findById("id").orElseThrow();
            assertEquals(ConnectionType.SSH, old.getConnectionType());
            assertEquals("{}", old.getConnectionOptions());

            String options = "{\"baudRate\":\"9600\"}";
            jdbi.useHandle(h -> h.execute("UPDATE connections SET connection_type='SERIAL',connection_options=? WHERE id='id'", options));
            DatabaseFactory.migrateVault(jdbi);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var serial = dao.findById("id").orElseThrow();
            assertEquals(ConnectionType.SERIAL, serial.getConnectionType());
            assertEquals(options, serial.getConnectionOptions());
            serial.setConnectionOptions("{}");
            dao.update(serial);
            assertEquals("{}", dao.findById("id").orElseThrow().getConnectionOptions());

            jdbi.useHandle(h -> h.execute("ALTER TABLE connections DROP COLUMN connection_options"));
            DatabaseFactory.initSchema(jdbi);
            assertEquals("{}", dao.findById("id").orElseThrow().getConnectionOptions());
        }
    }
}
