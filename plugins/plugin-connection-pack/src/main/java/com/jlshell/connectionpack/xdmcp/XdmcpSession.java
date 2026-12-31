package com.jlshell.connectionpack.xdmcp;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

/** Direct XDMCP query only. No broadcast, redirection, unauthenticated X11 or remote execution. */
final class XdmcpSession implements AutoCloseable {
    private static final byte[] AUTH = "MIT-MAGIC-COOKIE-1".getBytes(StandardCharsets.US_ASCII);
    private static final int DISPLAY_BASE = 6000;
    private final Set<Socket> peers = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile DatagramSocket manager;
    private volatile ServerSocket listener;
    private volatile byte[] cookie;
    private int sessionId;
    private int number;

    private static byte[] bytes(DataInputStream input) throws IOException {
        int length = input.readUnsignedShort();
        if (length > input.available()) throw new IOException("Invalid XDMCP field");
        return input.readNBytes(length);
    }

    private static void put(DataOutputStream output, byte[] data) throws IOException {
        output.writeShort(data.length);
        output.write(data);
    }

    private void send(int opcode, byte[] payload) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(payload.length + 6);
        buffer.putShort((short)1).putShort((short)opcode).putShort((short)payload.length).put(payload);
        manager.send(new DatagramPacket(buffer.array(), buffer.capacity()));
    }

    private DataInputStream receive(int expected) throws IOException {
        DatagramPacket packet = new DatagramPacket(new byte[8192], 8192);
        manager.receive(packet);
        var in = new DataInputStream(new ByteArrayInputStream(packet.getData(), 0, packet.getLength()));
        if (in.readUnsignedShort() != 1 || in.readUnsignedShort() != expected || in.readUnsignedShort() != in.available()) {
            throw new IOException("Display manager refused the request");
        }
        return in;
    }

    private void negotiate() throws IOException {
        send(2, new byte[]{0});
        var willing = receive(5);
        if (bytes(willing).length != 0) throw new IOException("Unsupported XDMCP authentication");
        bytes(willing);
        bytes(willing);
        var data = new ByteArrayOutputStream();
        var out = new DataOutputStream(data);
        out.writeShort(number);
        out.writeByte(1);
        out.writeShort(manager.getLocalAddress() instanceof Inet6Address ? 6 : 0);
        out.writeByte(1);
        put(out, manager.getLocalAddress().getAddress());
        out.writeInt(0);
        out.writeByte(1);
        put(out, AUTH);
        put(out, "JLShell".getBytes(StandardCharsets.US_ASCII));
        send(7, data.toByteArray());
        var accept = receive(8);
        sessionId = accept.readInt();
        if (bytes(accept).length != 0 || bytes(accept).length != 0 || !Arrays.equals(bytes(accept), AUTH)) {
            throw new IOException("Unsupported display authorization");
        }
        cookie = bytes(accept);
        if (cookie.length != 16 || accept.available() != 0) throw new IOException("Missing display cookie");
        data.reset();
        out.writeInt(sessionId);
        out.writeShort(number);
        put(out, "JLShell".getBytes(StandardCharsets.US_ASCII));
        send(10, data.toByteArray());
    }

    private void keepAlive() throws IOException {
        send(13, ByteBuffer.allocate(6).putShort((short)number).putInt(sessionId).array());
        var alive = receive(14);
        if (alive.readUnsignedByte() == 0 || alive.readInt() != sessionId) throw new IOException("Display closed");
    }

    private void bind() throws IOException {
        for (number = 10; number < 100; number++) {
            var server = new ServerSocket();
            try {
                server.bind(new InetSocketAddress(manager.getLocalAddress(), DISPLAY_BASE + number), 16);
                server.setSoTimeout(1000);
                listener = server;
                return;
            } catch (BindException busy) {
                server.close();
            } catch (IOException failure) {
                server.close();
                throw failure;
            }
        }
        throw new BindException("No available X display");
    }

    void run(ConnectionEndpoint endpoint, XDisplay display, IntConsumer connected) throws IOException {
        try {
            InetAddress target = InetAddress.getByName(endpoint.target());
            if (target.isAnyLocalAddress() || target.isMulticastAddress()) throw new IOException("Invalid display manager");
            manager = new DatagramSocket();
            if (closed.get()) return;
            manager.connect(target, endpoint.port());
            manager.setSoTimeout(6500);
            bind();
            if (closed.get()) return;
            negotiate();
            long start = System.nanoTime(), last = start;
            while (!closed.get()) {
                long now = System.nanoTime();
                if (!started.get() && now - start > 30_000_000_000L) throw new SocketTimeoutException();
                if (started.get() && now - last > 60_000_000_000L) {
                    keepAlive();
                    last = now;
                }
                Socket peer;
                try { peer = listener.accept(); }
                catch (SocketTimeoutException pending) { continue; }
                if (!peer.getInetAddress().equals(target) || peers.size() >= 32 || closed.get()) {
                    peer.close();
                    continue;
                }
                peers.add(peer);
                Thread.ofVirtual().name("x11-peer").start(() -> {
                    try (peer) {
                        if (closed.get()) return;
                        peer.setSoTimeout(5000);
                        peer.setTcpNoDelay(true);
                        InputStream input = peer.getInputStream();
                        boolean little = authenticate(input, cookie);
                        peer.setSoTimeout(0);
                        if (closed.get()) return;
                        if (started.compareAndSet(false, true)) connected.accept(number);
                        // Only the independently verified stream reaches the display implementation.
                        byte[] setup = new byte[11];
                        setup[little ? 1 : 2] = 11;
                        display.serve(new SequenceInputStream(new ByteArrayInputStream(setup), input),
                                peer.getOutputStream(), little);
                    } catch (Exception ignored) {
                        // Reject individual failed or unauthorized X11 clients without terminating other sessions.
                    } finally {
                        peers.remove(peer);
                    }
                });
            }
        } finally {
            close();
        }
    }

    static boolean authenticate(InputStream in, byte[] expected) throws IOException {
        byte[] header = in.readNBytes(12);
        if (header.length != 12 || header[0] != 'l' && header[0] != 'B') throw new IOException("X11 byte order");
        boolean little = header[0] == 'l';
        var setup = ByteBuffer.wrap(header).order(little ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        if (setup.getShort(2) != 11 || setup.getShort(4) != 0 || setup.getShort(6) != AUTH.length
                || setup.getShort(8) != 16 || !Arrays.equals(in.readNBytes(AUTH.length), AUTH)) {
            throw new IOException("X11 authorization required");
        }
        in.skipNBytes((-AUTH.length) & 3);
        byte[] provided = in.readNBytes(16);
        try {
            if (expected == null || expected.length != 16 || !MessageDigest.isEqual(provided, expected)) {
                throw new IOException("X11 authorization rejected");
            }
        } finally {
            Arrays.fill(provided, (byte)0);
        }
        return little;
    }

    @Override public void close() {
        closed.set(true);
        if (manager != null) manager.close();
        if (listener != null) try { listener.close(); } catch (IOException ignored) { }
        for (var peer : peers) try { peer.close(); } catch (IOException ignored) { }
        if (cookie != null) Arrays.fill(cookie, (byte)0);
    }
}
