package com.jlshell.connectionpack.mosh;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.common.Buffer;
import net.schmizz.sshj.transport.verification.HostKeyVerifier;
import net.schmizz.sshj.transport.verification.OpenSSHKnownHosts;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** The UDP peer is pinned to the authenticated SSH socket, never a host from shell output. */
final class MoshBootstrap implements AutoCloseable {
    private static final byte[] PREFIX = "MOSH CONNECT ".getBytes(StandardCharsets.US_ASCII);
    private static final String START = "mosh-server new -s -c 256 -l LANG=C.UTF-8";
    private final SSHClient client = new SSHClient();
    private final OpenSSHKnownHosts known;
    private volatile boolean closed;

    MoshBootstrap() throws IOException {
        this(new OpenSSHKnownHosts(Path.of(System.getProperty("user.home"), ".ssh", "known_hosts").toFile()));
    }

    MoshBootstrap(OpenSSHKnownHosts known) { this.known = known; }

    record Ticket(InetSocketAddress address, byte[] key) implements AutoCloseable {
        @Override public void close() { Arrays.fill(key, (byte) 0); }
        @Override public String toString() { return "Mosh session"; }
    }

    Ticket start(ConnectionEndpoint endpoint, String user, String privateKey, char[] password,
                 Predicate<String> trustUnknown) throws IOException {
        String host = endpoint.target();
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        client.setConnectTimeout(10_000);
        client.setTimeout(45_000);
        client.getTransport().setTimeoutMs(45_000);
        client.addHostKeyVerifier(new HostKeyVerifier() {
            private String trustedFingerprint;

            @Override public List<String> findExistingAlgorithms(String name, int port) {
                return known.findExistingAlgorithms(name, port);
            }

            @Override public synchronized boolean verify(String name, int port, PublicKey key) {
                if (closed) return false;
                if (!known.findExistingAlgorithms(name, port).isEmpty()) return known.verify(name, port, key);
                try {
                    byte[] sshKey = new Buffer.PlainBuffer().putPublicKey(key).getCompactData();
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(sshKey);
                    String fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest);
                    if (trustedFingerprint == null && trustUnknown.test(fingerprint)) trustedFingerprint = fingerprint;
                    return fingerprint.equals(trustedFingerprint);
                } catch (NoSuchAlgorithmException | RuntimeException failure) {
                    return false;
                }
            }
        });
        if (closed) throw new IOException("Cancelled");
        client.connect(host, endpoint.port());
        if (closed) throw new IOException("Cancelled");
        if (privateKey.isEmpty()) client.authPassword(user, password);
        else client.authPublickey(user, password.length == 0 ? client.loadKeys(privateKey) : client.loadKeys(privateKey, password));
        Arrays.fill(password, '\0');
        if (closed) throw new IOException("Cancelled");
        try (var session = client.startSession()) {
            session.allocateDefaultPTY();
            var command = session.exec(START);
            command.join(12, TimeUnit.SECONDS);
            if (command.isOpen()) throw new IOException("Mosh server did not detach");
            return parse(command.getInputStream(), new InetSocketAddress(client.getRemoteAddress(), endpoint.port()));
        }
    }

    static Ticket parse(InputStream input, InetSocketAddress peer) throws IOException {
        if (peer.isUnresolved()) throw new IOException("Missing SSH peer");
        byte[] line = new byte[256];
        int size = 0;
        try {
            for (int count = 0; count < 16384; count++) {
                int c = input.read();
                if (c == '\r') continue;
                if (c != '\n' && c != -1) {
                    if (size < line.length) line[size++] = (byte) c;
                    continue;
                }
                if (size >= PREFIX.length && Arrays.equals(line, 0, PREFIX.length, PREFIX, 0, PREFIX.length)) {
                    int i = PREFIX.length, port = 0;
                    while (i < size && line[i] >= '0' && line[i] <= '9') {
                        port = port * 10 + line[i++] - '0';
                        if (port > 65535) throw new IOException("Invalid UDP port");
                    }
                    if (port == 0 || size - i != 23 || line[i] != ' ') throw new IOException("Invalid Mosh response");
                    byte[] encoded = Arrays.copyOfRange(line, i + 1, size);
                    try {
                        byte[] key = Base64.getDecoder().decode(encoded);
                        if (key.length != 16) throw new IOException("Invalid Mosh session");
                        return new Ticket(new InetSocketAddress(peer.getAddress(), port), key);
                    } catch (IllegalArgumentException ignored) {
                        throw new IOException("Invalid Mosh session");
                    } finally {
                        Arrays.fill(encoded, (byte) 0);
                    }
                }
                if (c == -1) break;
                size = 0;
            }
            throw new IOException("Missing Mosh response");
        } finally {
            Arrays.fill(line, (byte) 0);
        }
    }

    @Override public void close() {
        closed = true;
        try { client.close(); } catch (IOException ignored) { }
    }
}
