package com.jlshell.connectionpack.vnc;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(12)
class RfbClientTest {
    @Test void readsPixelsSendsKeyboardMouseAndCloses() throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var client = new RfbClient()) {
            server.setSoTimeout(3000);
            var first = new CompletableFuture<BufferedImage>();
            char[] secret = "sample".toCharArray();
            var worker = executor.submit(() -> {
                try { client.run(server.getInetAddress().getHostAddress(), server.getLocalPort(), secret, false,
                        first::complete, text -> fail("unexpected clipboard")); }
                catch (SocketException closed) { if (!first.isDone()) throw closed; }
                return null;
            });
            try (var remote = server.accept()) {
                remote.setSoTimeout(3000);
                var in = new DataInputStream(remote.getInputStream());
                var out = new DataOutputStream(remote.getOutputStream());
                out.writeBytes("RFB 003.008\n");
                assertEquals("RFB 003.008\n", new String(in.readNBytes(12), StandardCharsets.US_ASCII));
                out.write(new byte[]{2, 1, 2});
                assertEquals(2, in.readUnsignedByte());
                out.write(new byte[16]);
                assertEquals(16, in.readNBytes(16).length);
                out.writeInt(0);
                assertEquals(1, in.readUnsignedByte());
                out.writeShort(3);
                out.writeShort(1);
                out.write(new byte[20]);
                in.skipNBytes(20);
                assertEquals(2, in.readUnsignedByte());
                in.skipNBytes(1);
                in.skipNBytes(in.readUnsignedShort()*4L);
                assertEquals(3, in.readUnsignedByte());
                in.skipNBytes(9);
                out.writeInt(3); // three rectangles
                rect(out, 0, 0);
                out.writeInt(0x11223300);
                rect(out, 1, 5);
                out.writeByte(2);
                out.writeInt(0x00ff0000);
                rect(out, 2, 1);
                out.writeInt(0);
                var img = first.get(3, TimeUnit.SECONDS);
                assertEquals(0xff332211, img.getRGB(0,0));
                assertEquals(0xff00ff00, img.getRGB(1,0));
                assertEquals(0xff332211, img.getRGB(2,0));
                assertArrayEquals(new char[6], secret);
                in.skipNBytes(10);
                client.key(true, 'A');
                client.pointer(1, 2, 0);
                assertArrayEquals(new byte[]{4,1,0,0,0,0,0,65,5,1,0,2,0,0}, in.readNBytes(14));
                client.close();
                assertEquals(-1, in.read());
                worker.get(3, TimeUnit.SECONDS);
            }
        }
    }

    private void rect(DataOutputStream out, int x, int encoding) throws IOException {
        out.writeShort(x); out.writeShort(0);
        out.writeShort(1); out.writeShort(1);
        out.writeInt(encoding);
    }

    @Test void neverSilentlyAcceptsUnauthenticatedServer() throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var client = new RfbClient()) {
            server.setSoTimeout(3000);
            var auth = executor.submit(() -> assertThrows(RfbClient.Failure.class,
                    () -> client.run(server.getInetAddress().getHostAddress(), server.getLocalPort(),
                            new char[0], false, frame -> fail(), text -> fail())));
            try (var remote = server.accept()) {
                var out = new DataOutputStream(remote.getOutputStream());
                out.writeBytes("RFB 003.003\n");
                out.writeInt(1);
                assertEquals(RfbClient.Problem.NO_AUTH, auth.get(3, TimeUnit.SECONDS).problem);
            }
        }
    }
}
