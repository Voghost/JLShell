package com.jlshell.connectionpack.mosh;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import net.schmizz.sshj.transport.verification.OpenSSHKnownHosts;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.command.AbstractCommandSupport;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.*;

class MoshProtocolTest {
    private static final InetSocketAddress PEER = new InetSocketAddress("127.0.0.1", 22);

    private static MoshBootstrap.Ticket parse(String text) throws IOException {
        return MoshBootstrap.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)), PEER);
    }

    @Test void sshChecksHostBeforeSendingPasswordAndStartsServerWithNoUserArguments() throws Exception {
        var key = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        var expected = KeyUtils.getFingerPrint(BuiltinDigests.sha256, key.getPublic());
        var command = new AtomicReference<String>();
        var attempts = new AtomicInteger();
        var known = new OpenSSHKnownHosts(new StringReader(""));
        var secret = new byte[16];
        new SecureRandom().nextBytes(secret);
        var encoded = Base64.getEncoder().withoutPadding().encodeToString(secret);
        try (var server = SshServer.setUpDefaultServer()) {
            server.setHost("127.0.0.1");
            server.setPort(0);
            server.setKeyPairProvider(KeyPairProvider.wrap(key));
            server.setPasswordAuthenticator((name, password, session) -> {
                attempts.incrementAndGet();
                return name.equals("guest") && password.equals("test");
            });
            server.setCommandFactory((channel, request) -> new AbstractCommandSupport(request, null) {
                @Override public void run() {
                    command.set(request);
                    try {
                        getOutputStream().write(("MOSH CONNECT 60001 " + encoded + "\r\n").getBytes(StandardCharsets.US_ASCII));
                        getOutputStream().flush();
                        onExit(0);
                    } catch (IOException error) { onExit(1); }
                }
            });
            server.start();
            var endpoint = new ConnectionEndpoint("mosh", "127.0.0.1", server.getPort(), "guest");
            try (var ssh = new MoshBootstrap(known)) {
                assertThrows(IOException.class, () -> ssh.start(endpoint, "guest", "", "test".toCharArray(), value -> false));
                assertEquals(0, attempts.get());
                assertNull(command.get());
            }
            char[] password = "test".toCharArray();
            try (var ssh = new MoshBootstrap(known);
                 var ticket = ssh.start(endpoint, "guest", "", password, expected::equals)) {
                assertEquals(1, attempts.get());
                assertEquals("mosh-server new -s -c 256 -l LANG=C.UTF-8", command.get());
                assertEquals(new InetSocketAddress(PEER.getAddress(), 60001), ticket.address());
                assertTrue(Arrays.equals(secret, ticket.key()));
                assertTrue(Arrays.equals(new char[password.length], password));
            }
        }
    }

    @Test void bootstrapAcceptsPtyBannersButOnlyUsesSshAddressAndClearsSecrets() throws IOException {
        byte[] key = new byte[16];
        new SecureRandom().nextBytes(key);
        String encoded = Base64.getEncoder().withoutPadding().encodeToString(key);
        var ticket = parse("MOSH IP 192.0.2.1\r\nMOSH CONNECT 60001 " + encoded + "\r\n");
        assertEquals(new InetSocketAddress(PEER.getAddress(), 60001), ticket.address());
        assertTrue(Arrays.equals(key, ticket.key()));
        assertFalse(ticket.toString().contains(encoded));
        ticket.close();
        assertTrue(Arrays.equals(new byte[16], ticket.key()));
    }

    @Test void malformedCredentialsAndHugeBannersAreRejectedWithoutEcho() {
        for (String text : new String[]{"MOSH CONNECT 0 private", "MOSH CONNECT 65536 private",
                "MOSH CONNECT 60000 private!!!!!!!!!!!!!!!", "x".repeat(16385)}) {
            var e = assertThrows(IOException.class, () -> parse(text));
            assertFalse(e.getMessage().contains("private"));
        }
    }

    @Test void resendCarriesOnlyUnacknowledgedInput() throws IOException {
        var input = new MoshConnector.Input();
        input.add(MoshWire.resize(80, 24));
        input.add(MoshWire.keys(new byte[]{'a'}));
        input.add(MoshWire.keys(new byte[]{'b'}));
        input.acknowledge(2);
        input.acknowledge(1);
        input.acknowledge(4);
        var remaining = input.frame(12);
        assertEquals(2, remaining.base());
        assertEquals(3, remaining.state());
        assertEquals(12, remaining.ack());
        assertArrayEquals(new byte[]{'b'}, MoshWire.terminalBytes(remaining.diff()));
        input.acknowledge(3);
        assertEquals(0, input.frame(12).diff().length);
    }

    @Test void inputIsFragmentedAndUnauthenticatedPacketsAreIgnored() throws IOException {
        byte[] key = new byte[16], noise = new byte[8192];
        var random = new SecureRandom();
        random.nextBytes(key);
        random.nextBytes(noise);
        var packets = new ArrayList<byte[]>();
        try (var wire = new MoshWire(key)) {
            wire.send(new MoshWire.Frame(0, 1, 0, MoshWire.keys(noise)), 123, packets::add);
            assertTrue(packets.size() > 1);
            long sequence = 0;
            for (byte[] packet : packets) {
                assertTrue(packet.length < 1024);
                assertEquals(++sequence, ByteBuffer.wrap(packet).getLong());
                assertNull(wire.receive(packet, packet.length, 456));
                packet[0] |= (byte) 0x80;
                assertNull(wire.receive(packet, packet.length, 456));
            }
        }
    }

    @Test void openingLoginDoesNotStartAConnection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = new MoshView(new ConnectionEndpoint("mosh", "example.invalid", 22, "test"), Locale.CHINA);
            view.close();
            view.close();
        });
    }
}
