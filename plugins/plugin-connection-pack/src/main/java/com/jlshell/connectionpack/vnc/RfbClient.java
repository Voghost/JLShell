package com.jlshell.connectionpack.vnc;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/** RFC 6143. A connection has one reader and one serialized writer. No network I/O on Swing. */
final class RfbClient implements AutoCloseable {
    enum Problem { AUTH, PASSWORD, NO_AUTH, UNSUPPORTED, INVALID }
    static final class Failure extends IOException {
        final Problem problem;
        Failure(Problem problem) { super(problem.name()); this.problem = problem; }
    }

    private final Socket socket = new Socket();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ArrayBlockingQueue<byte[]> messages = new ArrayBlockingQueue<>(512);
    private DataInputStream input;
    private DataOutputStream output;
    private BufferedImage image;
    private volatile Thread writer;
    private final byte[] row = new byte[8192 * 4];

    void run(String host, int port, char[] password, boolean allowNone,
             Consumer<BufferedImage> frame, Consumer<String> clipboard) throws IOException {
        try {
            try {
                socket.connect(new InetSocketAddress(host, port), 10000);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(15000);
                input = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 65536));
                output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                negotiate(password, allowNone);
            } finally {
                Arrays.fill(password, '\0');
            }
            output.writeByte(1); // share display
            output.flush();
            resize(input.readUnsignedShort(), input.readUnsignedShort());
            input.skipNBytes(16); // Request a fixed true-color format below.
            input.skipNBytes(length());
            output.writeInt(0); // SetPixelFormat, 3 padding bytes
            output.write(new byte[]{32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0});
            output.writeShort(0x0200);
            int[] encodings = {5, 1, 0, -223}; // Hextile, CopyRect, Raw, DesktopSize
            output.writeShort(encodings.length);
            for (int encoding : encodings) output.writeInt(encoding);
            output.flush();
            socket.setSoTimeout(0);
            writer = Thread.ofVirtual().name("vnc-output").start(this::writeLoop);
            request(false);
            while (!closed.get()) {
                switch (input.readUnsignedByte()) {
                    case 0 -> {
                        boolean resized = update();
                        frame.accept(image);
                        request(!resized);
                    }
                    case 1 -> {
                        input.skipNBytes(3);
                        input.skipNBytes(input.readUnsignedShort() * 6L);
                    }
                    case 2 -> { /* bell */ }
                    case 3 -> {
                        input.skipNBytes(3);
                        byte[] text = new byte[length()];
                        input.readFully(text);
                        clipboard.accept(new String(text, StandardCharsets.ISO_8859_1));
                    }
                    default -> throw invalid();
                }
            }
        } finally {
            close();
        }
    }

    private void negotiate(char[] password, boolean allowNone) throws IOException {
        String version = new String(input.readNBytes(12), StandardCharsets.US_ASCII);
        if (!version.matches("RFB 003\\.[0-9]{3}\\n")) throw invalid();
        int minor = Integer.parseInt(version.substring(8, 11));
        if (minor < 3) throw invalid();
        minor = minor >= 8 ? 8 : minor == 7 ? 7 : 3;
        output.writeBytes("RFB 003.00" + minor + "\n");
        output.flush();
        int type;
        if (minor == 3) {
            type = input.readInt();
        } else {
            int count = input.readUnsignedByte();
            boolean auth = false, none = false;
            for (int i = 0; i < count; i++) {
                int offered = input.readUnsignedByte();
                auth |= offered == 2;
                none |= offered == 1;
            }
            type = auth ? 2 : none ? 1 : 0;
        }
        if (type != 1 && type != 2) throw new Failure(Problem.UNSUPPORTED);
        if (type == 1 && !allowNone) throw new Failure(Problem.NO_AUTH);
        if (type == 2 && password.length == 0) throw new Failure(Problem.PASSWORD);
        if (minor != 3) {
            output.writeByte(type);
            output.flush();
        }
        if (type == 2) {
            byte[] challenge = new byte[16];
            input.readFully(challenge);
            byte[] key = new byte[8];
            try {
                for (int i = 0; i < Math.min(password.length, 8); i++) {
                    if (password[i] > 255) throw new Failure(Problem.PASSWORD);
                    key[i] = (byte) (Integer.reverse(password[i]) >>> 24);
                }
                Cipher des = Cipher.getInstance("DES/ECB/NoPadding");
                des.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "DES"));
                output.write(des.doFinal(challenge));
                output.flush();
            } catch (GeneralSecurityException failure) {
                throw new Failure(Problem.UNSUPPORTED);
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        }
        if ((type == 2 || minor == 8) && input.readInt() != 0) throw new Failure(Problem.AUTH);
    }

    private static Failure invalid() { return new Failure(Problem.INVALID); }

    private int length() throws IOException {
        int length = input.readInt();
        if (length < 0 || length > 1_048_576) throw invalid();
        return length;
    }

    private void resize(int w, int h) throws IOException {
        if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || (long) w * h > 16_777_216) throw invalid();
        image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    }

    private void bounds(int x, int y, int w, int h) throws IOException {
        if (w <= 0 || h <= 0 || x + w > image.getWidth() || y + h > image.getHeight()) throw invalid();
    }

    private boolean update() throws IOException {
        input.readUnsignedByte();
        int count = input.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            int x = input.readUnsignedShort(), y = input.readUnsignedShort();
            int w = input.readUnsignedShort(), h = input.readUnsignedShort();
            int encoding = input.readInt();
            if (encoding == -223) {
                if (i + 1 != count) throw invalid();
                resize(w, h);
                return true;
            }
            bounds(x, y, w, h);
            switch (encoding) {
                case 0 -> raw(x, y, w, h);
                case 1 -> {
                    int sx = input.readUnsignedShort(), sy = input.readUnsignedShort();
                    bounds(sx, sy, w, h);
                    var g = image.createGraphics();
                    try { g.copyArea(sx, sy, w, h, x - sx, y - sy); }
                    finally { g.dispose(); }
                }
                case 5 -> hextile(x, y, w, h);
                default -> throw invalid();
            }
        }
        return false;
    }

    private void raw(int x, int y, int width, int height) throws IOException {
        int[] rgb = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        for (int r = 0; r < height; r++) {
            input.readFully(row, 0, width * 4);
            int offset = (y + r) * image.getWidth() + x;
            for (int p = 0; p < width * 4; p += 4) {
                rgb[offset++] = (row[p] & 255) | (row[p+1] & 255) << 8 | (row[p+2] & 255) << 16;
            }
        }
    }

    private void hextile(int x, int y, int width, int height) throws IOException {
        var g = image.createGraphics();
        try {
            java.awt.Color background = null, foreground = null;
            for (int ty = y; ty < y + height; ty += 16) {
                for (int tx = x; tx < x + width; tx += 16) {
                    int w = Math.min(16, x + width - tx), h = Math.min(16, y + height - ty);
                    int flags = input.readUnsignedByte();
                    if ((flags & 1) != 0) {
                        raw(tx, ty, w, h);
                        background = foreground = null;
                        continue;
                    }
                    if ((flags & 2) != 0) background = pixel();
                    if (background == null) throw invalid();
                    g.setColor(background);
                    g.fillRect(tx, ty, w, h);
                    if ((flags & 4) != 0) foreground = pixel();
                    if ((flags & 8) == 0) continue;
                    int size = input.readUnsignedByte();
                    for (int i = 0; i < size; i++) {
                        var color = (flags & 16) != 0 ? pixel() : foreground;
                        int pos = input.readUnsignedByte(), shape = input.readUnsignedByte();
                        int dx = pos >>> 4, dy = pos & 15, sw = 1 + (shape >>> 4), sh = 1 + (shape & 15);
                        if (color == null || dx + sw > w || dy + sh > h) throw invalid();
                        g.setColor(color);
                        g.fillRect(tx + dx, ty + dy, sw, sh);
                    }
                }
            }
        } finally { g.dispose(); }
    }

    private java.awt.Color pixel() throws IOException {
        return new java.awt.Color(Integer.reverseBytes(input.readInt()));
    }

    private void request(boolean incremental) {
        int w = image.getWidth(), h = image.getHeight();
        enqueue(new byte[]{3, (byte)(incremental ? 1 : 0), 0, 0, 0, 0, (byte)(w >> 8), (byte)w, (byte)(h >> 8), (byte)h});
    }

    void key(boolean down, int key) {
        enqueue(java.nio.ByteBuffer.allocate(8).put((byte)4).put((byte)(down ? 1 : 0)).putShort((short)0).putInt(key).array());
    }

    void pointer(int mask, int x, int y) {
        enqueue(new byte[]{5, (byte)mask, (byte)(x >> 8), (byte)x, (byte)(y >> 8), (byte)y});
    }

    void paste(String value) {
        if (value.length() > 1_048_576) return;
        byte[] data = value.getBytes(StandardCharsets.ISO_8859_1);
        enqueue(java.nio.ByteBuffer.allocate(8 + data.length).putInt(6 << 24).putInt(data.length).put(data).array());
    }

    private void enqueue(byte[] bytes) {
        if (!closed.get() && !messages.offer(bytes)) close();
    }

    private void writeLoop() {
        try {
            while (!closed.get()) {
                output.write(messages.take());
                output.flush();
            }
        } catch (IOException | InterruptedException ignored) {
            close();
        }
    }

    @Override public void close() {
        if (closed.compareAndSet(false, true)) {
            try { socket.close(); } catch (IOException ignored) { }
            if (writer != null) writer.interrupt();
            messages.clear();
        }
    }
}
