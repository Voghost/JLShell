package com.jlshell.connectionpack.vnc;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Standalone protocol check. The fixture owns no real desktop, keyboard, mouse or clipboard. */
final class RfbProbe {
    public static void main(String[] args) throws Exception {
        Path fixture = Path.of(args[0]).toAbsolutePath();
        for (int minor : new int[]{8, 7, 3}) {
            probe(fixture, minor, true);
            probe(fixture, minor, false);
        }
    }

    private static void probe(Path fixture, int minor, boolean password) throws Exception {
        String secret = password ? UUID.randomUUID().toString().substring(0, 8) : "";
        var setup = new ProcessBuilder(fixture.toString());
        setup.environment().remove("JLSHELL_VNC_TEST_SECRET");
        setup.environment().remove("JLSHELL_RFB_TEST_NO_AUTH");
        setup.environment().put("JLSHELL_RFB_MINOR", Integer.toString(minor));
        if (password) setup.environment().put("JLSHELL_VNC_TEST_SECRET", secret);
        else setup.environment().put("JLSHELL_RFB_TEST_NO_AUTH", "1");
        Path log = fixture.resolveSibling("rfb-" + minor + "-" + password + ".log");
        setup.redirectError(log.toFile());
        var process = setup.start();
        var frames = new AtomicInteger();
        var ack = new AtomicBoolean();
        var update = new AtomicBoolean();
        try (var client = new RfbClient()) {
            String line = process.inputReader().readLine();
            if (line == null) throw new IllegalStateException("Fixture failed to start. See " + log);
            char[] credential = secret.toCharArray();
            Runnable finish = () -> {
                if (update.get() && ack.get()) client.close();
            };
            client.run("127.0.0.1", Integer.parseInt(line), credential, !password, image -> {
                if (frames.incrementAndGet() == 1) {
                    checkPattern(image);
                    client.key(true, 'A');
                    client.key(false, 'A');
                    client.pointer(1, 27, 38);
                    client.pointer(0, 27, 38);
                    client.paste("VNC test");
                } else if ((image.getRGB(64, 80) & 0xffffff) == 0xabc123) {
                    update.set(true);
                    finish.run();
                }
            }, text -> {
                ack.set(text.equals("ack"));
                finish.run();
            });
            if (!ack.get() || !update.get()) throw new AssertionError("Missing input acknowledgment or screen update");
            if (!Arrays.equals(credential, new char[credential.length])) throw new AssertionError("Secret not cleared");
            if (!process.waitFor(3, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new AssertionError("Fixture failed. See " + log);
            }
            System.out.println("PASS RFB 3." + minor + " password=" + password);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static void checkPattern(BufferedImage image) {
        if (image.getWidth() != 164 || image.getHeight() != 99) throw new AssertionError("Incorrect frame size");
        for (int y = 0; y < 99; y++) {
            for (int x = 0; x < 164; x++) {
                int expected = x < 96 ? (x > 30 && x < 40 && y > 20 && y < 65 ? 0x4caad1 : 0x27609c)
                        : (x * 7913 + y * 314159) & 0xffffff;
                if ((image.getRGB(x, y) & 0xffffff) != expected) {
                    throw new AssertionError("Unexpected pixel at " + x + ", " + y);
                }
            }
        }
    }
}
