package com.jlshell.connectionpack.rdp;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/** Loads the actual plugin JAR. The server and test-only password exist for one run. */
public class RdpLoopback {
    private final int port;
    private final String expectedFingerprint;
    private final String token = System.getenv("RDP_TEST_TOKEN");

    private RdpLoopback(int port, String expectedFingerprint) {
        this.port = port;
        this.expectedFingerprint = expectedFingerprint;
    }

    public static void main(String[] args) throws Exception {
        var test = new RdpLoopback(Integer.parseInt(args[0]), args[1]);
        if (args.length == 3) {
            test.reject(false, false);
            System.out.println("Hostname mismatch rejected before prompting.");
        } else {
            test.reject(true, false);
            test.reject(true, true);
            test.desktop();
            test.reject(true, false);
            System.out.println("Per-session trust, NLA, rendering and disconnect passed.");
        }
    }

    private void reject(boolean matchingName, boolean wrongPassword) throws Exception {
        int[] progress = {0, 0};
        char[] secret = (wrongPassword ? token + "wrong" : token).toCharArray();
        int result = RdpNative.run("127.0.0.1", port, "rdptest", "", secret, phase -> {
            progress[0] = Math.max(progress[0], phase);
            return phase == 3 ? -1 : 0;
        }, (pixels, w, h, l, t, r, b) -> 1, (cert, length) -> {
            try {
                if (!expectedFingerprint.equals(RdpCertificate.fingerprint(cert, length))) return 0;
                progress[1]++;
                return matchingName && wrongPassword ? 1 : 0;
            } catch (GeneralSecurityException e) {
                return 0;
            }
        });
        if (!Arrays.equals(new char[secret.length], secret)
                || progress[1] != (matchingName ? 1 : 0)
                || progress[0] != (wrongPassword ? 2 : 1)
                || result != (wrongPassword ? 5 : 4)) {
            throw new AssertionError("Unexpected rejection " + result + " " + Arrays.toString(progress));
        }
    }

    private void desktop() throws Exception {
        var endpoint = new ConnectionEndpoint("rdp", "127.0.0.1", port, "rdptest");
        var open = new FutureTask<>(() -> {
            var view = new RdpView(endpoint, Locale.ENGLISH);
            var password = find(view, JPasswordField.class).findFirst().orElseThrow();
            password.setText(token);
            password.postActionEvent();
            return view;
        });
        SwingUtilities.invokeAndWait(open);
        try (var view = open.get()) {
            await("fingerprint", () -> {
                var text = find(view, JTextArea.class).findFirst().orElse(null);
                if (text == null) return false;
                if (!text.getText().replace("\n", ":").contains(expectedFingerprint)) {
                    throw new AssertionError("Wrong fingerprint");
                }
                button(view, "Verified, trust once").doClick();
                return true;
            });
            await("desktop frame", () -> {
                var canvas = find(view, RdpCanvas.class).findFirst().orElse(null);
                if (canvas == null) return false;
                canvas.setSize(960, 540);
                var image = new BufferedImage(960, 540, BufferedImage.TYPE_INT_RGB);
                var g = image.createGraphics();
                try {
                    canvas.paint(g);
                } finally {
                    g.dispose();
                }
                if (image.getRGB(10, 10) == Color.BLACK.getRGB()) return false;
                if (image.getRGB(50, 50) != Color.BLACK.getRGB()) throw new AssertionError("Wrong frame");
                for (var listener : canvas.getKeyListeners()) {
                    listener.keyPressed(new KeyEvent(canvas, KeyEvent.KEY_PRESSED, 0, 0, KeyEvent.VK_A, 'a'));
                    listener.keyReleased(new KeyEvent(canvas, KeyEvent.KEY_RELEASED, 0, 0, KeyEvent.VK_A, 'a'));
                }
                for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED}) {
                    canvas.dispatchEvent(new MouseEvent(canvas, id, 0, 0, 49, 22, 1, false, MouseEvent.BUTTON1));
                }
                canvas.dispatchEvent(new MouseWheelEvent(canvas, MouseEvent.MOUSE_WHEEL, 0, 0,
                        49, 22, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1));
                return true;
            });
            Thread.sleep(400);
            SwingUtilities.invokeAndWait(() -> button(view, "Disconnect").doClick());
            await("disconnect", () -> find(view, JLabel.class).anyMatch(l -> "Disconnected".equals(l.getText())));
        }
    }

    private static void await(String step, BooleanSupplier done) throws Exception {
        for (int retry = 0; retry < 100; retry++) {
            var task = new FutureTask<>(done::getAsBoolean);
            SwingUtilities.invokeAndWait(task);
            if (task.get()) return;
            Thread.sleep(60);
        }
        throw new AssertionError("Timed out waiting for " + step);
    }

    private static JButton button(Container root, String label) {
        return find(root, JButton.class).filter(button -> label.equals(button.getText())).findFirst().orElseThrow();
    }

    private static <T> Stream<T> find(Component component, Class<T> type) {
        var self = type.isInstance(component) ? Stream.of(type.cast(component)) : Stream.<T>empty();
        return component instanceof Container container
                ? Stream.concat(self, Stream.of(container.getComponents()).flatMap(c -> find(c, type))) : self;
    }
}
