package com.jlshell.terminal.support;

import com.fazecast.jSerialComm.SerialPort;
import com.jediterm.core.util.TermSize;
import com.jlshell.core.model.ShellRequest;
import com.jlshell.core.model.TerminalSize;
import com.pty4j.unix.Pty;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ProtocolTerminalTest {
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    @Test void telnetNegotiatesSizeAndEscapesIacAndSubmitsEnterImmediately() throws Exception {
        var request = new ShellRequest(null, new TerminalSize(80, 24, 0, 0), null);
        try (var server = new ServerSocket(0, 1, LOOPBACK)) {
            var terminal = TelnetTerminal.open("telnet", LOOPBACK.getHostAddress(), server.getLocalPort(), request);
            try (var peer = server.accept()) {
                peer.setSoTimeout(3000);
                var input = peer.getInputStream();
                var output = peer.getOutputStream();
                output.write(new byte[]{-1, -3, 31, -1, -5, 1, 'O', 'K'}); // DO NAWS, WILL ECHO
                assertEquals("OK", read(terminal, 2));
                var negotiation = new ByteArrayOutputStream();
                for (int i = 0; i < 128; i++) {
                    int b = input.read();
                    assertNotEquals(-1, b);
                    negotiation.write(b);
                    if (b == 240) break; // SE
                }
                var negotiated = negotiation.toString(StandardCharsets.ISO_8859_1);
                assertTrue(negotiated.contains("\377\373\037")); // WILL NAWS
                assertTrue(negotiated.endsWith("\377\372\037\0P\0\030\377\360"));
                terminal.resize(new TermSize(255, 40));
                assertArrayEquals(new byte[]{-1, -6, 31, 0, -1, -1, 0, 40, -1, -16}, input.readNBytes(10));
                terminal.write(new byte[]{-1});
                terminal.write("go\r");
                assertArrayEquals(new byte[]{-1, -1, 'g', 'o', '\r', '\n'}, input.readNBytes(6));
                peer.shutdownOutput();
                assertEquals(-1, terminal.read(new char[1], 0, 1));
                terminal.closeFuture().get(3, TimeUnit.SECONDS);
                assertFalse(terminal.isConnected());
            } finally {
                terminal.close();
            }
        }
    }

    @Test void rshSendsSingleChannelHandshakeAndEditsTheDefaultShellLocally() throws Exception {
        // Exercise the protocol over loopback without needing OS permission to bind a reserved port.
        try (var server = new ServerSocket(0, 1, LOOPBACK);
             var client = new Socket(LOOPBACK, server.getLocalPort());
             var peer = server.accept()) {
            peer.setSoTimeout(3000);
            peer.getOutputStream().write(0);
            var terminal = RshTerminal.start("rsh", client, "remote", Map.of("localUser", "local"));
            try {
                var handshake = "\0local\0remote\0exec /bin/sh -i\0".getBytes(StandardCharsets.UTF_8);
                assertArrayEquals(handshake, peer.getInputStream().readNBytes(handshake.length));
                terminal.write("px\177wd\r\n");
                assertEquals("px\b \bwd\n", read(terminal, 8));
                assertEquals("pwd\n", new String(peer.getInputStream().readNBytes(4), StandardCharsets.UTF_8));
                peer.getOutputStream().write("/tmp\n".getBytes(StandardCharsets.UTF_8));
                assertEquals("/tmp\n", read(terminal, 5));
            } finally {
                terminal.close();
                terminal.closeFuture().get(3, TimeUnit.SECONDS);
            }
            assertTrue(client.isClosed());
        }
    }

    @Test void rshRejectsEmbeddedSeparatorsAndDoesNotExposeServerErrors() throws Exception {
        try (var server = new ServerSocket(0, 1, LOOPBACK);
             var client = new Socket(LOOPBACK, server.getLocalPort());
             var peer = server.accept()) {
            assertThrows(IllegalArgumentException.class,
                    () -> RshTerminal.start("rsh", client, "bad\0name", Map.of()));
            peer.getOutputStream().write("\1rejected\n".getBytes(StandardCharsets.UTF_8));
            assertThrows(RshTerminal.Rejected.class,
                    () -> RshTerminal.start("rsh", client, "", Map.of("localUser", "demo", "command", "pwd")));
            byte[] expected = "\0demo\0demo\0pwd\0".getBytes(StandardCharsets.UTF_8);
            assertArrayEquals(expected, peer.getInputStream().readNBytes(expected.length));
        }
    }

    @Test void serialSettingsAreValidatedBeforeAnyNativeIo() {
        assertEquals(new SerialTerminal.Settings(115200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY),
                SerialTerminal.Settings.parse(Map.of()));
        assertEquals(new SerialTerminal.Settings(9600, 7, SerialPort.TWO_STOP_BITS, SerialPort.EVEN_PARITY),
                SerialTerminal.Settings.parse(Map.of("baudRate", "9600", "dataBits", "7", "stopBits", "2", "parity", "even")));
        for (var setting : Map.of("baudRate", "-1", "dataBits", "10", "stopBits", "3", "parity", "weird").entrySet()) {
            assertThrows(IllegalArgumentException.class, () -> SerialTerminal.Settings.parse(Map.ofEntries(setting)));
        }
        assertThrows(IllegalArgumentException.class, () -> SerialTerminal.open("device", ".", Map.of()));
    }

    @Test @EnabledOnOs({OS.MAC, OS.LINUX})
    void serialExchangesBytesOnAnIsolatedPseudoTerminal() throws Exception {
        var pty = new Pty();
        try {
            var terminal = SerialTerminal.open("test", pty.getSlaveName(), Map.of());
            try {
                pty.getOutputStream().write("test".getBytes(StandardCharsets.UTF_8));
                assertEquals("test", read(terminal, 4));
                terminal.write("pong");
                assertArrayEquals("pong".getBytes(StandardCharsets.UTF_8), pty.getInputStream().readNBytes(4));
                var reading = new FutureTask<>(() -> terminal.read(new char[1], 0, 1));
                Thread.startVirtualThread(reading);
                assertThrows(java.util.concurrent.TimeoutException.class, () -> reading.get(100, TimeUnit.MILLISECONDS));
                terminal.close();
                assertEquals(-1, reading.get(2, TimeUnit.SECONDS));
            } finally {
                terminal.close();
                terminal.closeFuture().get(3, TimeUnit.SECONDS);
            }
        } finally {
            pty.close();
        }
    }

    @Test void streamReadsAndWritesUtf8AndClosesExactlyOnceEvenAfterEof() throws Exception {
        var closes = new AtomicInteger();
        var output = new ByteArrayOutputStream();
        var input = new ByteArrayInputStream("串口".getBytes(StandardCharsets.UTF_8));
        var terminal = new StreamTtyConnector("test", input, output, closes::incrementAndGet);
        terminal.resize(new TermSize(120, 60));
        assertEquals("串口", read(terminal, 2));
        terminal.write("测试\r");
        assertEquals("测试\r", output.toString(StandardCharsets.UTF_8));
        assertEquals(-1, terminal.read(new char[1], 0, 1));
        terminal.close();
        terminal.closeFuture().get(3, TimeUnit.SECONDS);
        assertEquals(1, closes.get());
    }

    @Test @DisabledOnOs(OS.WINDOWS)
    void shortLivedClientKeepsOutputUntilTheTerminalDrainsIt() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var client = LocalShellTtyConnector.client("test", new String[]{"/bin/echo", "literal $HOME"},
                    80, 24, executor);
            try {
                // Simulate a busy EDT that creates its terminal widget after the client has printed.
                Thread.sleep(200);
                assertTrue(client.privateTerminal());
                assertEquals("literal $HOME", read(client, 13));
                while (client.read(new char[2], 0, 2) > 0) { /* drain the line terminator */ }
                client.closeFuture().get(3, TimeUnit.SECONDS);
            } finally {
                client.close();
                client.closeFuture().get(3, TimeUnit.SECONDS);
            }
        }
    }

    private static String read(ManagedTtyConnector terminal, int length) throws IOException {
        char[] text = new char[length];
        for (int position = 0; position < length;) {
            int n = terminal.read(text, position, length - position);
            assertTrue(n > 0);
            position += n;
        }
        return new String(text);
    }
}
