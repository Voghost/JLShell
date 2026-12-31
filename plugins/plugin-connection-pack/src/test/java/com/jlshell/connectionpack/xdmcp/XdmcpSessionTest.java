package com.jlshell.connectionpack.xdmcp;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.swing.JPanel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class XdmcpSessionTest {
    private static final byte[] AUTH = "MIT-MAGIC-COOKIE-1".getBytes(StandardCharsets.US_ASCII);

    @Test void directManagerCanOpenAuthorizedX11AndQueryInputFocus() throws Exception {
        var host = InetAddress.getByName("127.0.0.1");
        try (var manager = new DatagramSocket(0, host);
             var display = new XDisplay(new JPanel(null), 1024, 768);
             var session = new XdmcpSession();
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            manager.setSoTimeout(5000);
            var started = new CompletableFuture<Integer>();
            var ui = executor.submit(() -> {
                session.run(new ConnectionEndpoint("xdmcp", host.getHostAddress(), manager.getLocalPort(), ""),
                        display, started::complete);
                return null;
            });
            try {
                DatagramPacket query = receive(manager, 2);
                send(manager, query, 5, new byte[6]);
                DatagramPacket request = receive(manager, 7);
                int displayNum = ByteBuffer.wrap(request.getData()).getShort(6);
                byte[] cookie = new byte[16];
                new java.security.SecureRandom().nextBytes(cookie);
                send(manager, request, 8, ByteBuffer.allocate(12 + AUTH.length + cookie.length)
                        .putInt(75).putInt(0).putShort((short)AUTH.length).put(AUTH).putShort((short)16).put(cookie).array());
                DatagramPacket manage = receive(manager, 10);
                assertEquals(75, ByteBuffer.wrap(manage.getData()).getInt(6));
                int port = displayNum + 6000;
                try (var bad = new Socket(host, port)) {
                    bad.setSoTimeout(3000);
                    bad.getOutputStream().write(setup(new byte[16]));
                    assertEquals(-1, bad.getInputStream().read());
                    assertFalse(started.isDone());
                }
                try (var x11 = new Socket(host, port)) {
                    x11.setSoTimeout(3000);
                    x11.getOutputStream().write(setup(cookie));
                    assertEquals(displayNum, started.get(3, TimeUnit.SECONDS));
                    var input = new DataInputStream(x11.getInputStream());
                    assertEquals(1, input.readUnsignedByte());
                    input.skipNBytes(5);
                    int length = Short.toUnsignedInt(Short.reverseBytes(input.readShort())) * 4;
                    var info = input.readNBytes(length);
                    assertEquals(length, info.length);
                    assertTrue(new String(info, StandardCharsets.ISO_8859_1).contains("JCraft"));
                    x11.getOutputStream().write(new byte[]{43, 0, 1, 0}); // GetInputFocus, little endian
                    assertEquals(1, input.readUnsignedByte());
                    input.skipNBytes(31);
                }
            } finally {
                session.close();
                try { ui.get(3, TimeUnit.SECONDS); }
                catch (ExecutionException failure) {
                    if (!(failure.getCause() instanceof SocketException)) throw failure;
                }
            }
        }
    }

    private byte[] setup(byte[] cookie) {
        return ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).put((byte)'l').put((byte)0)
                .putShort((short)11).putShort((short)0).putShort((short)AUTH.length).putShort((short)16)
                .putShort((short)0).put(AUTH).putShort((short)0).put(cookie).array();
    }

    private DatagramPacket receive(DatagramSocket socket, int expected) throws IOException {
        var message = new DatagramPacket(new byte[1024], 1024);
        socket.receive(message);
        var header = ByteBuffer.wrap(message.getData());
        assertEquals(1, header.getShort());
        assertEquals(expected, header.getShort());
        assertEquals(message.getLength() - 6, header.getShort());
        return message;
    }

    private void send(DatagramSocket socket, DatagramPacket peer, int code, byte[] body) throws IOException {
        var bytes = ByteBuffer.allocate(body.length+6).putShort((short)1).putShort((short)code)
                .putShort((short)body.length).put(body).array();
        socket.send(new DatagramPacket(bytes, bytes.length, peer.getSocketAddress()));
    }
}
