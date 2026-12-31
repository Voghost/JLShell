package com.jlshell.connectionpack.mosh;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.engines.AESEngine;
import org.bouncycastle.crypto.modes.OCBBlockCipher;
import org.bouncycastle.crypto.params.AEADParameters;
import org.bouncycastle.crypto.params.KeyParameter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Mosh SSP v2 framing. Each instance belongs to a single connection and a single I/O thread. */
final class MoshWire implements AutoCloseable {
    private static final int FRAGMENT = 960;
    private static final int FRAME_LIMIT = 4 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final byte[] key;
    private final Map<Integer, byte[]> fragments = new HashMap<>();
    private long sequence;
    private long sentFrame;
    private long receivingFrame = -1;
    private int fragmentCount = -1;
    private int fragmentBytes;
    private int peerTime = -1;
    private long receivedAt;
    private boolean closed;

    MoshWire(byte[] key) {
        if (key.length != 16) throw new IllegalArgumentException();
        this.key = key.clone();
    }

    record Frame(long base, long state, long ack, byte[] diff) {}

    @FunctionalInterface
    interface DatagramSink {
        void send(byte[] packet) throws IOException;
    }

    @FunctionalInterface
    private interface Encoder {
        void write(CodedOutputStream output) throws IOException;
    }

    private static byte[] protobuf(Encoder encoder) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes, 128);
        encoder.write(out);
        out.flush();
        return bytes.toByteArray();
    }

    // UserMessage and HostMessage are sequences of length-delimited instructions.
    private static byte[] instruction(int type, Encoder value) throws IOException {
        return protobuf(message -> message.writeByteArray(1,
                protobuf(item -> item.writeByteArray(type, protobuf(value)))));
    }

    static byte[] keys(byte[] bytes) throws IOException {
        return instruction(2, value -> value.writeByteArray(4, bytes));
    }

    static byte[] resize(int columns, int rows) throws IOException {
        return instruction(3, value -> {
            value.writeInt32(5, columns);
            value.writeInt32(6, rows);
        });
    }

    private static byte[] encode(Frame frame) throws IOException {
        byte[] padding = new byte[RANDOM.nextInt(17)];
        RANDOM.nextBytes(padding);
        return protobuf(out -> {
            out.writeUInt32(1, 2);
            out.writeUInt64(2, frame.base());
            out.writeUInt64(3, frame.state());
            out.writeUInt64(4, frame.ack());
            out.writeUInt64(5, frame.base());
            out.writeByteArray(6, frame.diff());
            out.writeByteArray(7, padding);
        });
    }

    private static Frame decode(byte[] bytes) throws IOException {
        CodedInputStream in = CodedInputStream.newInstance(bytes);
        int version = 0;
        long base = 0, state = 0, ack = 0;
        byte[] diff = new byte[0];
        for (int tag; (tag = in.readTag()) != 0; ) {
            switch (tag) {
                case 8 -> version = in.readUInt32();
                case 16 -> base = in.readUInt64();
                case 24 -> state = in.readUInt64();
                case 32 -> ack = in.readUInt64();
                case 50 -> diff = in.readByteArray();
                default -> in.skipField(tag);
            }
        }
        if (version != 2) throw new IOException("Unsupported SSP version");
        return new Frame(base, state, ack, diff);
    }

    static byte[] terminalBytes(byte[] diff) throws IOException {
        var terminal = new ByteArrayOutputStream();
        readMessages(diff, 10, item -> readMessages(item, 18,
                host -> readMessages(host, 34, terminal::writeBytes)));
        return terminal.toByteArray();
    }

    private static void readMessages(byte[] input, int wanted, DatagramSink sink) throws IOException {
        var in = CodedInputStream.newInstance(input);
        for (int tag; (tag = in.readTag()) != 0; ) {
            if (tag == wanted) sink.send(in.readByteArray());
            else in.skipField(tag); // Resize and echo feedback do not contain terminal paint.
        }
    }

    void send(Frame frame, long now, DatagramSink sink) throws IOException {
        if (closed) throw new IOException("Closed");
        var buffer = new ByteArrayOutputStream();
        try (var compressor = new DeflaterOutputStream(buffer)) {
            compressor.write(encode(frame));
        }
        byte[] payload = buffer.toByteArray();
        long id = ++sentFrame;
        for (int offset = 0; offset < payload.length; offset += FRAGMENT) {
            int length = Math.min(FRAGMENT, payload.length - offset);
            int index = offset / FRAGMENT;
            int last = offset + length == payload.length ? 0x8000 : 0;
            int timestamp = (int) (now & 0xffff);
            int echo = peerTime < 0 || now - receivedAt >= 1000 ? -1 : peerTime + (int) (now - receivedAt);
            peerTime = -1;
            byte[] fragment = ByteBuffer.allocate(14 + length)
                    .putShort((short) (timestamp == 0xffff ? 0 : timestamp)).putShort((short) echo)
                    .putLong(id).putShort((short) (index | last)).put(payload, offset, length).array();
            if (++sequence <= 0) throw new IOException("SSP packet sequence exhausted");
            try {
                sink.send(packet(true, sequence, fragment, 0, fragment.length));
            } catch (InvalidCipherTextException error) {
                throw new IOException("Cannot encode SSP datagram");
            } finally {
                Arrays.fill(fragment, (byte) 0);
            }
        }
    }

    Frame receive(byte[] datagram, int length, long now) throws IOException {
        if (closed || length <= 8 + 16 + 14 || length > 2048) return null;
        long nonce = ByteBuffer.wrap(datagram).getLong();
        if (nonce >= 0) return null; // The high bit distinguishes server-to-client packets.
        byte[] plaintext;
        try {
            plaintext = packet(false, nonce, datagram, 8, length - 8);
        } catch (InvalidCipherTextException ignored) {
            return null; // Never parse or acknowledge unauthenticated data.
        }
        var input = ByteBuffer.wrap(plaintext);
        int timestamp = Short.toUnsignedInt(input.getShort());
        input.getShort();
        long id = input.getLong();
        int flags = Short.toUnsignedInt(input.getShort());
        int part = flags & 0x7fff;
        if (id < receivingFrame || part >= 8192) return null;
        if (id != receivingFrame) {
            receivingFrame = id;
            fragments.clear();
            fragmentCount = -1;
            fragmentBytes = 0;
        }
        if (fragments.containsKey(part)) return null;
        if (timestamp != 0xffff) {
            receivedAt = now;
            peerTime = timestamp;
        }
        if ((flags & 0x8000) != 0) fragmentCount = part + 1;
        fragmentBytes += input.remaining();
        if (fragmentBytes > FRAME_LIMIT) throw new IOException("Oversized SSP frame");
        fragments.put(part, Arrays.copyOfRange(plaintext, input.position(), plaintext.length));
        if (fragmentCount != fragments.size()) return null;
        var encoded = new ByteArrayOutputStream(fragmentBytes);
        for (int i = 0; i < fragmentCount; i++) {
            byte[] chunk = fragments.get(i);
            if (chunk == null) return null;
            encoded.writeBytes(chunk);
        }
        try (var stream = new InflaterInputStream(new ByteArrayInputStream(encoded.toByteArray()))) {
            byte[] decoded = stream.readNBytes(FRAME_LIMIT + 1);
            if (decoded.length > FRAME_LIMIT) throw new IOException("Oversized SSP output");
            return decode(decoded);
        }
    }

    // Standard AES-128-OCB3 with the protocol's 96-bit nonce and 128-bit tag.
    private byte[] packet(boolean encrypt, long sequence, byte[] data, int offset, int length)
            throws InvalidCipherTextException {
        var cipher = new OCBBlockCipher(AESEngine.newInstance(), AESEngine.newInstance());
        byte[] nonce = ByteBuffer.allocate(12).putInt(0).putLong(sequence).array();
        cipher.init(encrypt, new AEADParameters(new KeyParameter(key), 128, nonce));
        int start = encrypt ? 8 : 0;
        byte[] result = new byte[start + cipher.getOutputSize(length)];
        if (encrypt) ByteBuffer.wrap(result).putLong(sequence);
        int count = cipher.processBytes(data, offset, length, result, start);
        cipher.doFinal(result, start + count);
        return result;
    }

    @Override public void close() {
        closed = true;
        fragments.clear();
        Arrays.fill(key, (byte) 0);
    }
}
