package com.jlshell.connectionpack.mosh;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.TtyConnector;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** One UDP owner per terminal. A socket change retains the key, packet sequence and both SSP states. */
final class MoshConnector implements TtyConnector {
    enum Status { ONLINE, RETRYING, ENDED, FAILED }

    private static final byte[] EMPTY = new byte[0];
    private final InetSocketAddress remote;
    private final MoshWire wire;
    private final Consumer<Status> status;
    private final PipedOutputStream output = new PipedOutputStream();
    private final InputStreamReader reader;
    private final CompletableFuture<Integer> exit = new CompletableFuture<>();
    private final ArrayDeque<byte[]> queued = new ArrayDeque<>();
    private int queuedBytes;
    private volatile boolean stopping;

    MoshConnector(InetSocketAddress remote, byte[] key, Consumer<Status> status) throws IOException {
        this.remote = remote;
        this.status = status;
        reader = new InputStreamReader(new PipedInputStream(output, 256 * 1024), StandardCharsets.UTF_8);
        wire = new MoshWire(key);
        resize(new TermSize(80, 24));
        Thread.ofVirtual().name("connection-pack-mosh").start(this::run);
    }

    @Override public void write(String text) throws IOException { write(text.getBytes(StandardCharsets.UTF_8)); }

    @Override public synchronized void write(byte[] bytes) throws IOException {
        if (stopping) throw new IOException("Closed");
        if (bytes.length + (long) queuedBytes > 256 * 1024) throw new IOException("Mosh input queue full");
        for (int offset = 0; offset < bytes.length; offset += 4096) {
            enqueue(MoshWire.keys(Arrays.copyOfRange(bytes, offset, Math.min(offset + 4096, bytes.length))));
        }
    }

    @Override public synchronized void resize(TermSize size) {
        if (stopping || queuedBytes > 256 * 1024) return;
        try {
            enqueue(MoshWire.resize(Math.clamp(size.getColumns(), 1, 1000), Math.clamp(size.getRows(), 1, 600)));
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void enqueue(byte[] instruction) {
        queued.add(instruction);
        queuedBytes += instruction.length;
    }

    private synchronized byte[] drain() {
        if (queued.isEmpty()) return EMPTY;
        var combined = new ByteArrayOutputStream();
        while (!queued.isEmpty() && combined.size() < 4096) {
            byte[] item = queued.remove();
            queuedBytes -= item.length;
            combined.writeBytes(item);
            Arrays.fill(item, (byte) 0);
        }
        return combined.toByteArray();
    }

    @Override public int read(char[] chars, int offset, int length) throws IOException {
        return reader.read(chars, offset, length);
    }

    @Override public boolean ready() throws IOException { return reader.ready(); }
    @Override public int waitFor() throws InterruptedException {
        try { return exit.get(); }
        catch (java.util.concurrent.ExecutionException ex) { return 1; }
    }
    @Override public boolean isConnected() { return !stopping; }
    @Override public String getName() { return "Mosh"; }

    @Override public void close() {
        stopping = true;
        // A full terminal pipe must not delay the final UDP shutdown indefinitely.
        try { output.close(); } catch (IOException ignored) { }
    }

    private static long now() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()); }

    private DatagramSocket connect() throws SocketException {
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.connect(remote);
            socket.setSoTimeout(16);
            return socket;
        } catch (SocketException | RuntimeException error) {
            socket.close();
            throw error;
        }
    }

    private void send(DatagramSocket socket, MoshWire.Frame frame) throws IOException {
        wire.send(frame, now(), bytes -> socket.send(new DatagramPacket(bytes, bytes.length)));
    }

    /** The diff is cumulative from the latest acknowledged input state. Never replay accepted keystrokes. */
    static final class Input {
        private final ArrayDeque<byte[]> outstanding = new ArrayDeque<>();
        private int size;
        long base;
        long state;

        boolean hasCapacity() { return size < 16 * 1024 && outstanding.size() < 128; }

        void add(byte[] diff) {
            state++;
            outstanding.add(diff);
            size += diff.length;
        }

        void acknowledge(long value) {
            if (value > state || value <= base) return;
            while (base < value) {
                byte[] applied = outstanding.remove();
                size -= applied.length;
                Arrays.fill(applied, (byte) 0);
                base++;
            }
        }

        MoshWire.Frame frame(long hostState) {
            var diff = new ByteArrayOutputStream(size);
            for (byte[] d : outstanding) diff.writeBytes(d);
            return new MoshWire.Frame(base, state, hostState, diff.toByteArray());
        }
    }

    private void run() {
        var input = new Input();
        long server = 0;
        boolean online = false, retrying = false, failed = false;
        long heard = now(), rebound = heard, sendAt = heard;
        byte[] buffer = new byte[2048];
        DatagramSocket socket = null;
        try {
            while (!stopping) {
                long time = now();
                long silent = time - heard;
                if (silent > (online ? 120_000 : 20_000)) throw new SocketTimeoutException();
                if (silent >= 5000 && !retrying) {
                    retrying = true;
                    status.accept(Status.RETRYING);
                }
                if (socket != null && retrying && time - rebound >= 5000) {
                    socket.close();
                    socket = null;
                }
                MoshWire.Frame frame;
                try {
                    if (socket == null) {
                        socket = connect();
                        rebound = sendAt = time;
                    }
                    byte[] added = input.hasCapacity() ? drain() : EMPTY;
                    if (added.length != 0 || time >= sendAt) {
                        if (added.length != 0 || input.state == input.base) input.add(added);
                        var outgoing = input.frame(server);
                        try { send(socket, outgoing); }
                        finally { Arrays.fill(outgoing.diff(), (byte) 0); }
                        sendAt = time + (outgoing.diff().length == 0 ? 2000 : retrying ? 1000 : 250);
                    }
                    var packet = new DatagramPacket(buffer, buffer.length);
                    socket.receive(packet);
                    frame = wire.receive(buffer, packet.getLength(), now());
                } catch (SocketTimeoutException ignored) {
                    continue;
                } catch (SocketException unavailable) {
                    if (socket != null) socket.close();
                    socket = null;
                    Thread.sleep(500);
                    continue;
                }
                if (frame == null) continue;
                heard = now();
                if (!online || retrying) status.accept(Status.ONLINE);
                online = true;
                retrying = false;
                input.acknowledge(frame.ack());
                if (frame.state() == -1) {
                    server = -1;
                    break;
                }
                // A terminal is an evolving screen. A delta against a different screen is unsafe
                // to paint. Re-ack our actual state and let the server rebase or retransmit it.
                if (frame.base() == server && frame.state() > server) {
                    byte[] paint = MoshWire.terminalBytes(frame.diff());
                    if (paint.length > 0) {
                        output.write(paint);
                        output.flush();
                    }
                    server = frame.state();
                }
                if (frame.diff().length != 0) sendAt = Math.min(sendAt, heard + 25);
            }
        } catch (IOException | InterruptedException | RuntimeException error) {
            failed = !stopping;
        } finally {
            stopping = true;
            if (socket != null) {
                try { send(socket, new MoshWire.Frame(input.base, -1, server, EMPTY)); }
                catch (IOException | RuntimeException ignored) { }
                socket.close();
            }
            wire.close();
            input.acknowledge(input.state);
            synchronized (this) {
                queued.forEach(item -> Arrays.fill(item, (byte) 0));
                queued.clear();
            }
            try { output.close(); } catch (IOException ignored) { }
            exit.complete(failed ? 1 : 0);
            status.accept(failed ? Status.FAILED : Status.ENDED);
        }
    }
}
