package com.jlshell.connectionpack.files;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Predicate;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.common.Buffer;
import net.schmizz.sshj.sftp.FileAttributes;
import net.schmizz.sshj.sftp.OpenMode;
import net.schmizz.sshj.sftp.SFTPClient;
import net.schmizz.sshj.transport.verification.HostKeyVerifier;

final class SftpFiles implements FileSession {
    private final SSHClient ssh = new SSHClient();
    private SFTPClient sftp;

    void connect(ConnectionEndpoint endpoint, String user, char[] password, String key, Predicate<String> confirm)
            throws IOException {
        // No ~/.ssh or agent lookup. Pin the approved key only for rekeys on this connection.
        ssh.addHostKeyVerifier(new HostKeyVerifier() {
            private String accepted;

            @Override public List<String> findExistingAlgorithms(String host, int port) {
                return List.of();
            }

            @Override public synchronized boolean verify(String host, int port, PublicKey serverKey) {
                try {
                    byte[] wireKey = new Buffer.PlainBuffer().putPublicKey(serverKey).getCompactData();
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(wireKey);
                    String fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest);
                    if (accepted == null && confirm.test(fingerprint)) accepted = fingerprint;
                    return fingerprint.equals(accepted);
                } catch (NoSuchAlgorithmException | RuntimeException failure) {
                    return false;
                }
            }
        });
        String host = endpoint.target();
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        ssh.setConnectTimeout(12_000);
        // The fingerprint dialog allows 100 seconds for verification.
        ssh.setTimeout(120_000);
        ssh.getTransport().setTimeoutMs(120_000);
        try {
            ssh.connect(host, endpoint.port());
            if (key.isEmpty()) ssh.authPassword(user, password);
            else ssh.authPublickey(user, password.length == 0 ? ssh.loadKeys(key) : ssh.loadKeys(key, password));
        } finally {
            Arrays.fill(password, '\0');
        }
        var keepAlive = ssh.getConnection().getKeepAlive();
        keepAlive.setKeepAliveInterval(30);
        if (keepAlive.getState() == Thread.State.NEW) keepAlive.start();
        sftp = ssh.newSFTPClient();
    }

    @Override public Directory list(String directory) throws IOException {
        String path = sftp.canonicalize(directory == null ? "." : directory);
        var items = new ArrayList<Entry>();
        for (var file : sftp.ls(path)) {
            if (file.isDirectory() || file.isRegularFile()) {
                var attributes = file.getAttributes();
                var time = attributes.has(FileAttributes.Flag.ACMODTIME) ? Instant.ofEpochSecond(attributes.getMtime()) : null;
                items.add(new Entry(file.getName(), file.isDirectory(), attributes.getSize(), time));
            }
        }
        return new Directory(path, FileSession.parent(path), items, null);
    }

    @Override public void read(String path, OutputStream output) throws IOException {
        try (var file = sftp.open(path, EnumSet.of(OpenMode.READ));
             var input = file.new ReadAheadRemoteFileInputStream(16)) {
            input.transferTo(output);
        }
    }

    @Override public void upload(String directory, Path source) throws IOException {
        String path = child(directory, source.getFileName().toString());
        try (var file = sftp.open(path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC));
             var out = file.new RemoteFileOutputStream(0, 16)) {
            Files.copy(source, out);
        }
    }

    @Override public void close() throws IOException {
        try {
            if (sftp != null) sftp.close();
        } finally {
            ssh.close();
        }
    }
}
