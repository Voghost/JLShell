package com.jlshell.connectionpack.rdp;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.sun.jna.Memory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(12)
class RdpViewTest {
    @Test
    void mapsKeysAndCoalescesMotionWithoutDroppingTransitions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var input = new RdpInput();
            var canvas = new RdpCanvas(input);
            var ctrl = new KeyEvent(canvas, KeyEvent.KEY_PRESSED, 1, 0, KeyEvent.VK_CONTROL,
                    KeyEvent.CHAR_UNDEFINED, KeyEvent.KEY_LOCATION_RIGHT);
            assertEquals(0xe01d, RdpInput.scan(ctrl));
            input.key(RdpInput.scan(ctrl), true);
            input.pointer(1, 0, 4, 10);
            input.pointer(1, 0, 12, 21);
            input.pointer(2, 3, 12, 21);
            input.pointer(4, -120, 12, 21);
            assertEquals(0x0005_e01d_0000_0000L, input.poll());
            assertEquals(0x0001_0000_000c_0015L, input.poll());
            assertEquals(0x0002_0003_000c_0015L, input.poll());
            assertEquals(0x0004_ff88_000c_0015L, input.poll());
            assertEquals(0, input.poll());
            input.key(0x11, true);
            input.reset();
            assertEquals(7L << 48, input.poll());
            assertEquals(0, input.poll());
        });
    }

    @Test
    void copiesNativePixelsAndTranslatesPointerAcrossLetterbox() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var input = new RdpInput();
            var canvas = new RdpCanvas(input);
            canvas.setSize(8, 8);
            try (Memory pixels = new Memory(8 * 4)) {
                pixels.clear();
                pixels.setInt(0, 0x123456);
                assertEquals(1, canvas.draw(pixels, 65535, 65535, 0, 0, 1, 1));
                assertEquals(1, canvas.draw(pixels, 4, 2, 0, 2, 2, 3));
                assertEquals(0, canvas.draw(pixels, 4, 2, 0, 0, 3, 1));
                pixels.clear();
                pixels.setInt(7 * 4, 0xabcdef);
                assertEquals(0, canvas.draw(pixels, 4, 2, 3, 1, 3, 1));
            }
            var image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try {
                canvas.paint(graphics);
            } finally {
                graphics.dispose();
            }
            assertEquals(0xff000000, image.getRGB(0, 0));
            assertEquals(0xff123456, image.getRGB(0, 2));
            assertEquals(0xffabcdef, image.getRGB(7, 5));
            canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_MOVED, 0, 0, 6, 5, 0, false));
            assertEquals(0x0001_0000_0003_0001L, input.poll());
        });
    }

    @Test
    void rejectsMalformedCertificatesBeforeAskingForTrust() {
        try (Memory bytes = new Memory(16)) {
            bytes.clear();
            assertThrows(GeneralSecurityException.class, () -> RdpCertificate.fingerprint(bytes, 16));
            assertThrows(GeneralSecurityException.class, () -> RdpCertificate.fingerprint(bytes, 65537));
        }
    }

    @Test
    void rejectsDowngradeWithoutSendingTheUserOrCredentials() throws Exception {
        try (var listener = loopback(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var server = executor.submit(() -> {
                try (Socket socket = listener.accept()) {
                    var request = readNegotiation(socket);
                    // X.224 Connection Confirm selecting unencrypted Standard RDP Security.
                    socket.getOutputStream().write(HexFormat.of().parseHex("030000130ed000001234000200080000000000"));
                    assertEquals(-1, socket.getInputStream().read());
                    return request;
                }
            });
            char[] password = "mock-secret".toCharArray();
            var auth = new AtomicBoolean();
            var result = RdpNative.run("127.0.0.1", listener.getLocalPort(), "demo-account", "", password,
                    stage -> {
                        if (stage >= 2) auth.set(true);
                        return 0;
                    }, (p, w, h, l, t, r, b) -> 1, (p, n) -> 0);
            var request = server.get(5, TimeUnit.SECONDS);
            assertFalse(request.contains("demo-account"));
            assertFalse(request.contains("mock-secret"));
            assertFalse(auth.get());
            assertEquals(3, result);
            assertArrayEquals(new char[password.length], password);
        }
    }

    @Test
    void closingTheViewCancelsNegotiationAndWipesPassword() throws Exception {
        try (var listener = loopback()) {
            var endpoint = new ConnectionEndpoint("rdp", "127.0.0.1", listener.getLocalPort(), "DEV\\demo");
            var open = new FutureTask<>(() -> {
                var view = new RdpView(endpoint, Locale.ENGLISH);
                assertEquals(java.util.List.of("demo", "DEV"), components(view)
                        .filter(c -> c.getClass() == JTextField.class)
                        .map(c -> ((JTextField) c).getText()).toList());
                var field = components(view).filter(JPasswordField.class::isInstance)
                        .map(JPasswordField.class::cast).findFirst().orElseThrow();
                field.setText("test-input");
                field.postActionEvent();
                assertEquals(0, field.getDocument().getLength());
                return view;
            });
            SwingUtilities.invokeLater(open);
            var view = open.get(4, TimeUnit.SECONDS);
            try (Socket socket = listener.accept()) {
                readNegotiation(socket);
                SwingUtilities.invokeAndWait(view::close);
                assertEquals(-1, socket.getInputStream().read());
            } finally {
                view.close();
            }
        }
    }

    private static ServerSocket loopback() throws IOException {
        var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        socket.setSoTimeout(5000);
        return socket;
    }

    private static String readNegotiation(Socket socket) throws IOException {
        socket.setSoTimeout(4000);
        var in = new DataInputStream(socket.getInputStream());
        assertEquals(0x0300, in.readUnsignedShort());
        int size = in.readUnsignedShort();
        assertTrue(size >= 19);
        byte[] data = in.readNBytes(size - 4);
        assertEquals(size - 4, data.length);
        return new String(data, StandardCharsets.ISO_8859_1);
    }

    private static Stream<Component> components(Component root) {
        return root instanceof Container container
                ? Stream.concat(Stream.of(root), Stream.of(container.getComponents()).flatMap(RdpViewTest::components))
                : Stream.of(root);
    }
}
