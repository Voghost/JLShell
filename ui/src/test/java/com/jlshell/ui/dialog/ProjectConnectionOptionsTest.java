package com.jlshell.ui.dialog;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.HostKeyVerificationMode;
import com.jlshell.data.config.DatabaseFactory;
import com.jlshell.data.entity.AuthenticationType;
import com.jlshell.ui.model.ConnectionFormData;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.service.ConnectionProfileService;
import com.jlshell.ui.service.VaultService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ProjectConnectionOptionsTest {
    @Test void projectRoundTripRetainsProtocolsAndEmptyOptionalFields(@TempDir Path directory) throws Exception {
        try (var db = DatabaseFactory.createDataSource("jdbc:sqlite::memory:")) {
            var jdbi = DatabaseFactory.createJdbi(db);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var vault = new VaultService(jdbi, null, null);
            var service = new ConnectionProfileService(jdbi, null, null, vault);
            var project = service.saveProject(null, "Protocols", "");
            var options = Map.of("provider", "com.jlshell.connection-pack", "kind", "file");
            for (var type : List.of(ConnectionType.LOCAL_SHELL, ConnectionType.WSL, ConnectionType.EXTENSION)) {
                service.save(new ConnectionFormData(null, type.name(), type == ConnectionType.EXTENSION ? "/tmp" : "",
                        0, "", AuthenticationType.PASSWORD, "discard-me", "", "", HostKeyVerificationMode.STRICT,
                        "", "", false, project.id(), type, null, null, null, List.of(), "", options));
            }
            var path = directory.resolve("project.json");
            ProjectManagerDialog.exportProjectConfig(path.toFile(), project, service, vault, "");
            assertFalse(Files.readString(path).contains("discard-me"));
            var unknown = directory.resolve("unknown.json");
            Files.writeString(unknown, Files.readString(path).replace("EXTENSION", "UNSUPPORTED"));
            assertThrows(IllegalArgumentException.class,
                    () -> ProjectManagerDialog.importProjectConfig(unknown.toFile(), service, vault, ""));
            assertEquals(1, service.listProjects().size());
            var imported = ProjectManagerDialog.importProjectConfig(path.toFile(), service, vault, "");
            var profiles = service.listProfilesByProject(imported.id());
            assertEquals(3, profiles.size());
            for (ConnectionProfile profile : profiles) {
                boolean extension = profile.connectionType() == ConnectionType.EXTENSION;
                assertEquals(extension ? options : Map.of(), profile.options());
                assertEquals(extension ? "/tmp" : "", profile.host());
                assertEquals("", profile.username());
                assertEquals(0, profile.port());
                assertEquals(profile.displayName(), profile.connectionType().name());
            }
        }
    }
}
