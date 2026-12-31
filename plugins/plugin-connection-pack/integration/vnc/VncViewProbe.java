package com.jlshell.connectionpack.vnc;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.swing.*;

/** Drive the shipped Swing view without access to the real display, keyboard, or clipboard. */
public final class VncViewProbe {
    private static Object read(Object source, String name) {
        try {
            var field = source.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(source);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var request = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(request);
        return request.get();
    }

    private static void await(BooleanSupplier ready) throws Exception {
        for (int i = 0; i < 250; ++i) {
            if (edt(ready::getAsBoolean)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for VNC");
    }

    public static void main(String[] args) throws Exception {
        var fixture = Path.of(args[0]).toAbsolutePath();
        var setup = new ProcessBuilder(fixture.toString());
        var secret = UUID.randomUUID().toString().substring(0, 8);
        setup.environment().put("JLSHELL_RFB_MINOR", "8");
        setup.environment().put("JLSHELL_VNC_TEST_SECRET", secret);
        setup.redirectError(fixture.resolveSibling("rfb-swing.log").toFile());
        var server = setup.start();
        try {
            int port = Integer.parseInt(server.inputReader().readLine());
            var endpoint = new ConnectionEndpoint("vnc", "127.0.0.1", port, "");
            var view = edt(() -> {
                var page = new VncView(endpoint, Locale.ENGLISH);
                var password = (JPasswordField) read(page, "password");
                password.setText(secret);
                password.postActionEvent();
                if (password.getPassword().length != 0) throw new AssertionError("Password not cleared");
                return page;
            });
            var screen = (JComponent) read(view, "screen");
            try {
                await(() -> read(screen, "image") != null);
                edt(() -> {
                    // Fit at 2x. Server requires a press and release at remote position (27, 38).
                    screen.setSize(328, 198);
                    var frame = new BufferedImage(328, 198, BufferedImage.TYPE_INT_RGB);
                    var g = frame.createGraphics();
                    try { screen.paint(g); } finally { g.dispose(); }
                    if ((frame.getRGB(70, 60) & 0xffffff) != 0x4caad1) throw new AssertionError("Frame");
                    long now = System.currentTimeMillis();
                    for (var listener : screen.getKeyListeners()) {
                        listener.keyPressed(new KeyEvent(screen, KeyEvent.KEY_PRESSED, now, 0, KeyEvent.VK_A, 'A'));
                        listener.keyReleased(new KeyEvent(screen, KeyEvent.KEY_RELEASED, now, 0, KeyEvent.VK_A, 'A'));
                    }
                    screen.dispatchEvent(new MouseEvent(screen, MouseEvent.MOUSE_PRESSED, now,
                            MouseEvent.BUTTON1_DOWN_MASK, 54, 76, 1, false, MouseEvent.BUTTON1));
                    screen.dispatchEvent(new MouseEvent(screen, MouseEvent.MOUSE_RELEASED, now,
                            0, 54, 76, 1, false, MouseEvent.BUTTON1));
                    ((RfbClient) read(view, "client")).paste("VNC test");
                    return null;
                });
                await(() -> "ack".equals(read(view, "remoteText"))
                        && (((BufferedImage) read(screen, "image")).getRGB(64, 80) & 0xffffff) == 0xabc123);
                edt(() -> { ((JButton) read(view, "toggle")).doClick(); return null; });
                if (!server.waitFor(4, TimeUnit.SECONDS) || server.exitValue() != 0) throw new AssertionError("Disconnect");
            } finally {
                edt(() -> { view.close(); return null; });
            }
            System.out.println("PASS VNC Swing login, scaled display, keyboard, mouse, frame update and disconnect");
        } finally {
            if (server.isAlive()) server.destroyForcibly();
        }
    }
}
