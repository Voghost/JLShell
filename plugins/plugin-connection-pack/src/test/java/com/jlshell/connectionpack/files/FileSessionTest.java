package com.jlshell.connectionpack.files;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(35)
class FileSessionTest {
    @TempDir Path root;

    @Test void copiesLocallyAndNeverTruncatesAnExistingDestinationOnFailure() throws IOException {
        var local = new LocalFiles();
        Path source = Files.writeString(root.resolve("临时.txt"), "Hello");
        Path folder = Files.createDirectory(root.resolve("sub"));
        var listing = local.list(source.toString());
        assertEquals("临时.txt", listing.selected());
        assertEquals("sub", listing.entries().getFirst().name());
        assertEquals(root.toString(), local.list(folder.toString()).parent());
        local.upload(folder.toString(), source);
        Path copy = folder.resolve(source.getFileName());
        assertEquals("Hello", LocalFiles.preview(copy.toString()).text());
        assertThrows(IOException.class, () -> local.download("missing", copy, true));
        assertThrows(IOException.class, () -> local.download(source.toString(), copy, false));
        assertEquals("Hello", Files.readString(copy));
        try (var files = Files.list(folder)) { assertEquals(1, files.count()); }
        assertThrows(IllegalArgumentException.class, () -> local.child(root.toString(), "../file"));
        assertThrows(IllegalArgumentException.class, () -> local.child(root.toString(), "a\r\nb"));
        Files.write(copy, new byte[500_000]);
        var binary = LocalFiles.preview(copy.toString());
        assertTrue(binary.binary());
        assertTrue(binary.truncated());
    }

    @Test void constructsOfflineOnEdtAndOpensAndPreviewsALocalFile() throws Exception {
        for (String kind : List.of("ftp", "sftp", "s3")) {
            var endpoint = new ConnectionEndpoint(kind, kind.equals("s3") ? "s3://" : "127.0.0.1", 21, "");
            FilesView form = edt(() -> new FilesView(endpoint, Locale.ENGLISH));
            assertNotNull(edt(() -> find(form, JPasswordField.class)));
            form.close();
            form.close();
        }
        var file = Files.writeString(root.resolve("readme.txt"), "可复制的内容");
        var endpoint = new ConnectionEndpoint("file", file.toString(), 0, "");
        try (var form = edt(() -> new FilesView(endpoint, Locale.CHINA))) {
            JTable table = edt(() -> find(form, JTable.class));
            for (int i = 0; i < 100 && edt(table::getSelectedRow) < 0; i++) Thread.sleep(20);
            assertEquals(0, edt(table::getSelectedRow));
            edt(() -> { table.getActionMap().get("files.open").actionPerformed(null); return null; });
            var preview = edt(() -> find(form, JTextArea.class));
            for (int i = 0; i < 100 && edt(preview::getText).isEmpty(); i++) Thread.sleep(20);
            assertEquals("可复制的内容", edt(preview::getText));
        }
    }

    private static <T> T find(Container container, Class<T> type) {
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) return type.cast(component);
            if (component instanceof Container child) {
                T value = find(child, type);
                if (value != null) return value;
            }
        }
        return null;
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    @Test void sftpVerifiesTheKeyBeforeAuthenticationAndTransfersThroughRealChannels() throws Exception {
        var remote = Files.createDirectory(root.resolve("remote"));
        Files.createDirectory(remote.resolve("sub"));
        var attempts = new AtomicInteger();
        var key = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        var path = root.resolve("key");
        try (var out = Files.newOutputStream(path)) {
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(key, "test", null, out);
        }
        try (var server = SshServer.setUpDefaultServer()) {
            server.setHost("127.0.0.1");
            server.setPort(0);
            server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider());
            server.setPasswordAuthenticator((user, password, session) -> {
                attempts.incrementAndGet();
                return user.equals("guest") && password.equals("test");
            });
            server.setPublickeyAuthenticator((user, candidate, session) -> candidate.equals(key.getPublic()));
            server.setFileSystemFactory(new VirtualFileSystemFactory(remote));
            server.setSubsystemFactories(List.of(new SftpSubsystemFactory.Builder().build()));
            server.start();
            var endpoint = new ConnectionEndpoint("sftp", "127.0.0.1", server.getPort(), "guest");
            var fingerprint = new AtomicReference<String>();
            try (var session = new SftpFiles()) {
                assertThrows(IOException.class, () -> session.connect(endpoint, "guest", "test".toCharArray(), "",
                        value -> { fingerprint.set(value); return false; }));
                assertEquals(0, attempts.get());
                assertTrue(fingerprint.get().startsWith("SHA256:"));
            }
            try (var session = new SftpFiles()) {
                session.connect(endpoint, "guest", "test".toCharArray(), "", fingerprint.get()::equals);
                assertEquals("sub", session.list(null).entries().getFirst().name());
                Path source = Files.writeString(root.resolve("中文.txt"), "test".repeat(40_000));
                session.upload("/sub", source);
                assertEquals("中文.txt", session.list("/sub").entries().getFirst().name());
                session.download("/sub/中文.txt", root.resolve("out"), false);
                assertEquals(-1L, Files.mismatch(source, root.resolve("out")));
            }
            try (var session = new SftpFiles()) {
                session.connect(endpoint, "guest", new char[0], path.toString(), fingerprint.get()::equals);
                assertEquals("/", session.list("/sub").parent());
                assertEquals(1, attempts.get());
            }
        }
    }
}
