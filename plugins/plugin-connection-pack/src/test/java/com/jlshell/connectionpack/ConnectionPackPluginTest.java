package com.jlshell.connectionpack;

import com.google.gson.JsonParser;
import com.jlshell.plugin.api.JlShellProgramPlugin;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.jlshell.plugin.api.connection.ConnectionKind;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.ServiceLoader;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionPackPluginTest {
    private static final Locale EN = Locale.ENGLISH;
    private static final Locale ZH = Locale.SIMPLIFIED_CHINESE;

    private static ConnectionEndpoint endpoint(String kind, String target, int port) {
        return new ConnectionEndpoint(kind, target, port, "");
    }

    @Test void serviceAndStaticMetadataMatch() throws IOException {
        var plugin = ServiceLoader.load(JlShellProgramPlugin.class).findFirst().orElseThrow();
        try (var in = getClass().getResourceAsStream("/META-INF/jlshell-plugin.json")) {
            assertNotNull(in);
            var metadata = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("PROGRAM", metadata.get("scope").getAsString());
            assertEquals(plugin.getClass().getName(), metadata.get("entrypoint").getAsString());
            assertEquals(plugin.id(), metadata.get("id").getAsString());
            assertEquals(plugin.version(), metadata.get("version").getAsString());
            assertEquals(plugin.minHostVersionInclusive(), metadata.get("minHostVersion").getAsString());
            assertEquals(plugin.maxHostVersionInclusive(), metadata.get("maxHostVersion").getAsString());
            assertEquals(plugin.displayName(ZH), metadata.get("displayName").getAsString());
            assertEquals(plugin.description(ZH), metadata.get("description").getAsString());
            var english = metadata.getAsJsonObject("translations").getAsJsonObject("en");
            assertEquals(plugin.displayName(EN), english.get("displayName").getAsString());
            assertEquals(plugin.description(EN), english.get("description").getAsString());
        }
    }

    @Test void editorMetadataNeedsNoInstalledClient() {
        var plugin = new ConnectionPackPlugin();
        for (var locale : List.of(EN, ZH)) {
            var kinds = plugin.connectionKinds(locale);
            assertEquals(List.of("xdmcp", "rdp", "vnc", "ftp", "sftp", "file", "browser", "mosh", "s3"),
                    kinds.stream().map(ConnectionKind::id).toList());
            assertEquals(List.of(177, 3389, 5900, 21, 22, 0, 0, 22, 0),
                    kinds.stream().map(ConnectionKind::defaultPort).toList());
            assertTrue(kinds.stream().noneMatch(kind -> kind.help().isBlank() || kind.placeholder().isBlank()));
        }
    }

    @Test void invalidTargetsAreRejectedBothOnSaveAndOnOpen() {
        var plugin = new ConnectionPackPlugin();
        for (var ep : List.of(
                endpoint("file", "relative/file", 0), endpoint("file", "//network/share/file", 0),
                endpoint("file", "\\\\server\\share", 0), endpoint("browser", "file:///tmp/a", 0),
                endpoint("browser", "javascript:alert(1)", 0), endpoint("browser", "https://name:secret@host/", 0),
                endpoint("browser", "https://example.com/path?token=secret", 0), endpoint("browser", "https://host/#secret", 0),
                endpoint("browser", "http://host/%00", 0), endpoint("browser", "http://host:99999", 0),
                endpoint("s3", "s3://test:secret@host/", 0), endpoint("s3", "s3://bucket/file?sig=secret", 0),
                endpoint("s3", "https://s3.console.aws.amazon.com.example/", 0), endpoint("s3", "s3://../redirect", 0),
                endpoint("s3", "s3://bucket:1234/key", 0), endpoint("s3", "s3://bucket/key#secret", 0),
                endpoint("s3", "--endpoint-url", 0), endpoint("rdp", "/cert:ignore", 3389),
                endpoint("xdmcp", "-ac", 177), endpoint("vnc", "host::5900", 5900),
                endpoint("mosh", "user@server", 22), endpoint("mosh", "server;ls", 22),
                endpoint("sftp", "-Fconfig", 22), endpoint("sftp", "server:other-path", 22),
                new ConnectionEndpoint("ftp", "host", 21, "test,secret"),
                new ConnectionEndpoint("sftp", "host", 22, "-oSomething"),
                endpoint("ftp", "host", 0), endpoint("bogus", "host", 21))) {
            var failure = assertThrows(IllegalArgumentException.class, () -> plugin.validateConnection(ep, ZH));
            assertFalse(failure.getMessage().contains("secret"));
        }
    }

    @Test void nineEmbeddedViewsAreIndependentAndReleaseOnDisable(@TempDir Path root) throws Exception {
        var plugin = new ConnectionPackPlugin();
        plugin.activate(null);
        var pages = new java.util.ArrayList<JComponent>();
        SwingUtilities.invokeAndWait(() -> {
            for (var kind : plugin.connectionKinds(ZH)) {
                String sample = switch (kind.id()) {
                    case "file" -> root.toString();
                    case "browser" -> "http://127.0.0.1:1/";
                    case "s3" -> "s3://my-bucket/中文/";
                    default -> "192.0.2.1";
                };
                var target = endpoint(kind.id(), sample, kind.defaultPort());
                var view = plugin.connectionView(target, ZH);
                assertInstanceOf(AutoCloseable.class, view);
                assertEquals(1, view.getComponentCount());
                pages.add(view);
            }
            var rdp = new ConnectionEndpoint("rdp", "desktop.test", 3389, "DOMAIN\\user");
            plugin.validateConnection(rdp, ZH);
            var another = plugin.connectionView(rdp, EN);
            assertNotSame(another.getComponent(0), pages.get(1).getComponent(0));
            assertDoesNotThrow(((AutoCloseable)another)::close);
            assertDoesNotThrow(((AutoCloseable)another)::close);
            assertEquals(0, another.getComponentCount());
        });
        plugin.deactivate();
        SwingUtilities.invokeAndWait(() -> {
            for (var view : pages) assertEquals(0, view.getComponentCount());
            var endpoint = endpoint("vnc", "desktop.test", 5900);
            assertThrows(IllegalStateException.class, () -> plugin.connectionView(endpoint, ZH));
            plugin.activate(null);
            assertNotNull(plugin.connectionView(endpoint, ZH));
            plugin.deactivate();
        });
    }
}
