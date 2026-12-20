package com.jlshell.ui.service;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.HostKeyVerificationMode;
import com.jlshell.data.config.DatabaseFactory;
import com.jlshell.data.entity.AuthenticationType;
import com.jlshell.ui.model.ConnectionFormData;
import com.jlshell.ui.model.ConnectionTags;
import com.jlshell.ui.service.importer.ManualJsonParser;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ConnectionTagsTest {
    @Test void normalizesMixedSeparatorsAndKeepsFirstSpellingAndSpacesWithinTags() {
        var tags = ConnectionTags.parse(" , 生产，Prod, prod、East Asia；测试;生产\tQA\n PROD, ");
        assertEquals(List.of("生产", "Prod", "East Asia", "测试", "QA"), tags);
        assertThrows(UnsupportedOperationException.class, () -> tags.add("other"));
        assertEquals(List.of(), ConnectionTags.parse(null));
        assertEquals(List.of(), ConnectionFormData.empty(null).tags());
        assertEquals("", ConnectionFormData.empty(null).iconKey());
        assertEquals(List.of("生产", "DB"), ConnectionTags.decode("生产,DB"));
        assertEquals(List.of("[dev]"), ConnectionTags.decode("[dev]"));
        var singleTags = List.of("财务,开发", "客户，业务", "San Jose; CA", "含\"引号\"");
        assertEquals(singleTags, ConnectionTags.decode(ConnectionTags.encode(singleTags)));
    }

    @Test void importsJsonAndCarriesTagsAcrossCopyFolderChangeAndReload(@TempDir Path directory) {
        var input = new ManualJsonParser(null).parseJsonText("""
                [{"host":"db.example.test", "user":"fixture","tags":["prod","数据库，华东","PROD"],"iconKey":"database"},
                 {"host":"db2.example.test","user":"fixture","tags":"legacy,DB"}]
                """);
        assertEquals(List.of("legacy", "DB"), input.getLast().tags());
        var tags = List.of("prod", "数据库，华东");
        String url = "jdbc:sqlite:" + directory.resolve("profiles.db");
        try (var db = DatabaseFactory.createDataSource(url)) {
            var jdbi = DatabaseFactory.createJdbi(db);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var service = new ConnectionProfileService(jdbi, null, null, null);
            var saved = service.saveImported(input.getFirst());
            assertEquals(tags, saved.tags());
            assertEquals(tags, service.loadForm(saved.id()).tags());
            assertEquals("database", service.loadForm(saved.id()).iconKey());
            var folder = service.saveFolder(null, "Test", null, null);
            var copy = saved.toCopyFormData().withFolderId(folder.id());
            assertNull(copy.id());
            assertEquals("", copy.password());
            assertEquals("database", copy.iconKey());
            assertEquals(tags, service.saveImported(copy).tags());
        }
        try (var db = DatabaseFactory.createDataSource(url)) {
            var service = new ConnectionProfileService(DatabaseFactory.createJdbi(db), null, null, null);
            var profiles = service.listProfilesByProject(null);
            assertEquals(2, profiles.size());
            profiles.forEach(profile -> assertEquals(tags, profile.tags()));
            profiles.forEach(profile -> assertEquals("database", profile.iconKey()));
        }
    }

    @Test void editsAndClearsTagsOnLocalConnections() {
        try (var db = DatabaseFactory.createDataSource("jdbc:sqlite::memory:")) {
            var jdbi = DatabaseFactory.createJdbi(db);
            DatabaseFactory.initSchema(jdbi);
            DatabaseFactory.migrateVault(jdbi);
            var service = new ConnectionProfileService(jdbi, null, null, null);
            var id = service.save(local(null, List.of("开发"))).id();
            assertEquals(List.of("开发"), service.loadForm(id).tags());
            assertEquals("ubuntu", service.loadForm(id).iconKey());
            service.save(local(id, List.of("本地", "本地", "Dev")));
            assertEquals(List.of("本地", "Dev"), service.loadForm(id).tags());
            service.save(local(id, List.of()));
            assertTrue(service.loadForm(id).tags().isEmpty());
            assertEquals("", service.loadForm(id).iconKey());
        }
    }

    private ConnectionFormData local(String id, List<String> tags) {
        return new ConnectionFormData(id, "Local", "", 0, "", AuthenticationType.PASSWORD, "", "", "",
                HostKeyVerificationMode.STRICT, "", "", false, null, ConnectionType.LOCAL_SHELL, null, null, null, tags,
                tags.isEmpty() ? "" : "ubuntu");
    }
}
