package com.jlshell.ui.service;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.HostKeyVerificationMode;
import com.jlshell.core.model.SessionId;
import com.jlshell.data.config.DatabaseFactory;
import com.jlshell.data.crypto.AesGcmCredentialCipher;
import com.jlshell.data.dao.ConnectionDao;
import com.jlshell.data.dao.CredentialDao;
import com.jlshell.data.entity.AuthenticationType;
import com.jlshell.data.entity.VaultEncryptionMode;
import com.jlshell.plugin.api.event.ConnectionCreatedEvent;
import com.jlshell.plugin.loader.PluginRuntimeServices;
import com.jlshell.ui.model.ConnectionFormData;
import com.jlshell.ui.model.ConnectionOptions;
import com.jlshell.ui.model.VaultEntryFormData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.crypto.KeyGenerator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConnectionOptionsTest {
    private static final Map<String, String> EXTENSION = Map.of(
            "provider", "com.jlshell.connection-pack", "kind", "sftp");

    @Test void roundTripsEndpointsAndPreservesOptionsOnCopyAndEdit() {
        try (var db = DatabaseFactory.createDataSource("jdbc:sqlite::memory:")) {
            var jdbi = DatabaseFactory.createJdbi(db);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var service = new ConnectionProfileService(jdbi, null, null, null);
            var forms = List.of(
                    form(null, ConnectionType.TELNET, "telnet.test", 0, "", Map.of()),
                    form(null, ConnectionType.RSH, "rsh.test", 0, "remote",
                            Map.of("localUser", "local", "command", "exec /bin/sh -i")),
                    form(null, ConnectionType.SERIAL, "COM1", 0, "",
                            Map.of("baudRate", "115200", "dataBits", "8", "stopBits", "1", "parity", "none")),
                    form(null, ConnectionType.WSL, "", 0, "", Map.of()),
                    form(null, ConnectionType.WSL, "Ubuntu", 0, "user", Map.of()),
                    form(null, ConnectionType.LOCAL_SHELL, "", 0, "", Map.of()),
                    form(null, ConnectionType.EXTENSION, "sftp.test", 2222, "user", EXTENSION));
            assertEquals(23, forms.get(0).port());
            assertEquals(514, forms.get(1).port());
            assertEquals(0, forms.get(2).port());
            for (var form : forms) {
                var saved = service.save(form);
                var loaded = service.loadForm(saved.id());
                assertEquals(form.options(), loaded.options());
                assertEquals(form.host(), loaded.host());
                assertEquals(form.port(), loaded.port());
                assertEquals(form.username(), loaded.username());
                assertEquals(form.connectionType(), loaded.connectionType());
                assertFalse(saved.summary().contains(":0"));
                assertFalse(saved.summary().startsWith("@"));
                assertNull(loaded.vaultEntryId());
                assertTrue(loaded.password().isEmpty());
                assertNull(loaded.keyContent());
                assertThrows(IllegalArgumentException.class, () -> service.toConnectionRequest(saved.id()));
                assertThrows(IllegalArgumentException.class,
                        () -> new ConnectionShareService().exportShareText(loaded, "test-code", false));
                var copy = service.saveImported(saved.toCopyFormData().withFolderId(null));
                assertEquals(form.options(), copy.options());
                assertNotEquals(saved.id(), copy.id());
                assertEquals(saved.options(), service.save(loaded).options());
            }
            assertEquals(2 * forms.size(), service.listProfiles().size());
            assertTrue(service.listFavoriteProfiles().stream().noneMatch(f -> f.hostInfo().contains(":0")));
            assertEquals(0, jdbi.withHandle(h -> h.createQuery("SELECT COUNT(*) FROM credentials")
                    .mapTo(Integer.class).one()).intValue());
        }
    }

    @Test void recentTerminalsTrackDisconnectWithoutCopyingLaunchDetails() {
        try (var db = DatabaseFactory.createDataSource("jdbc:sqlite::memory:")) {
            var jdbi = DatabaseFactory.createJdbi(db);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var service = new ConnectionProfileService(jdbi, null, null, null);
            var profile = service.save(form(null, ConnectionType.RSH, "rsh.test", 514, "user",
                    Map.of("command", "exec /bin/sh -i")));
            var closed = new CompletableFuture<Void>();
            var recorded = service.trackTerminalSession(SessionId.randomId(), profile, closed, Runnable::run);
            assertEquals("CONNECTED", service.listRecentSessions(1).getFirst().state());
            closed.complete(null);
            recorded.join();
            var recent = service.listRecentSessions(1).getFirst();
            assertEquals("CLOSED", recent.state());
            assertNotNull(recent.closedAt());
            assertEquals(profile.summary(), recent.summary());
            assertEquals("RSH", jdbi.withHandle(h -> h.createQuery("SELECT remote_address FROM session_history")
                    .mapTo(String.class).one()));
        }
    }

    @Test void switchingFromSshClearsBothCredentialPathsWithoutDeletingVaultEntries() throws Exception {
        try (var db = DatabaseFactory.createDataSource("jdbc:sqlite::memory:")) {
            var jdbi = DatabaseFactory.createJdbi(db);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var cipher = new AesGcmCredentialCipher(KeyGenerator.getInstance("AES").generateKey());
            var vault = new VaultService(jdbi, cipher, null);
            var service = new ConnectionProfileService(jdbi, cipher, null, vault);
            var connections = jdbi.onDemand(ConnectionDao.class);
            var credentials = jdbi.onDemand(CredentialDao.class);
            String vaultId = vault.save(new VaultEntryFormData(null, "sample", AuthenticationType.PASSWORD,
                    VaultEncryptionMode.SYSTEM, "fixture", "", "", "", null)).id();
            for (String source : new String[] {null, vaultId}) {
                String id = service.save(new ConnectionFormData(null, "start", "example.test", 22, "test",
                        AuthenticationType.PASSWORD, "fixture", "", "", HostKeyVerificationMode.STRICT, "", "",
                        false, null, ConnectionType.SSH, null, source, null)).id();
                var old = connections.findById(id).orElseThrow();
                if (source == null) assertNotNull(old.getCredentialId());
                else assertEquals(vaultId, old.getVaultEntryId());

                var update = form(id, ConnectionType.SERIAL, "COM2", 0, "",
                        Map.of("password", "fixture", "provider", "ignored", "baudRate", "9600"));
                service.save(update);
                var changed = connections.findById(id).orElseThrow();
                assertNull(changed.getCredentialId());
                assertNull(changed.getVaultEntryId());
                assertEquals(Map.of("baudRate", "9600"), ConnectionOptions.decode(changed.getConnectionOptions()));
                if (source == null) assertTrue(credentials.findById(old.getCredentialId()).isEmpty());
                assertEquals("fixture", vault.loadForm(vaultId).password());
            }
        }
    }

    @Test void extensionTargetsAreNotBroadcastAsSshHostNames() {
        var events = new ArrayList<ConnectionCreatedEvent>();
        try (var db = DatabaseFactory.createDataSource("jdbc:sqlite::memory:");
             var registration = PluginRuntimeServices.hostEvents("test.connections")
                     .subscribe(ConnectionCreatedEvent.class, events::add)) {
            var jdbi = DatabaseFactory.createJdbi(db);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var service = new ConnectionProfileService(jdbi, null, null, null);
            var extension = service.save(form(null, ConnectionType.EXTENSION, "sftp.test", 22, "", EXTENSION));
            var ssh = service.saveImported(new ConnectionFormData(null, "ssh", "example.test", 22, "user",
                    AuthenticationType.PASSWORD, "", "", "", HostKeyVerificationMode.STRICT, "", "",
                    false, null, ConnectionType.SSH, null, null, null));
            assertTrue(events.stream().anyMatch(event -> event.connectionId().equals(ssh.id())));
            assertFalse(events.stream().anyMatch(event -> event.connectionId().equals(extension.id())));
        }
    }

    @Test void rejectsInvalidTargetsAndIncompleteExtensionsBeforePersistence() {
        var service = new ConnectionProfileService(null, null, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> service.save(form(null, ConnectionType.TELNET, "", 0, "", Map.of())));
        assertThrows(IllegalArgumentException.class,
                () -> service.save(form(null, ConnectionType.RSH, "test", 65536, "", Map.of())));
        assertThrows(IllegalArgumentException.class,
                () -> service.saveImported(form(null, ConnectionType.EXTENSION, "test", 0, "", Map.of())));
        assertThrows(IllegalArgumentException.class, () -> service.save(form(null, ConnectionType.EXTENSION,
                "https://user:secret@example.test", 0, "", EXTENSION)));
        assertEquals(Map.of(), ConnectionOptions.decode("{broken"));
        assertEquals(Map.of(), ConnectionOptions.decode("[]"));
    }

    private static ConnectionFormData form(String id, ConnectionType type, String target, int port,
                                           String user, Map<String, String> options) {
        return new ConnectionFormData(id, type.name(), target, port, user, AuthenticationType.PRIVATE_KEY,
                "ignored", "ignored", "ignored", HostKeyVerificationMode.STRICT, "", "/ssh-only", true,
                null, type, null, "ignored", "ignored", List.of("tag"), "terminal", options);
    }
}
