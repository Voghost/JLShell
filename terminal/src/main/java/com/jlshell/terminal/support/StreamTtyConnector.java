package com.jlshell.terminal.support;

import com.jediterm.core.util.TermSize;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** UTF-8 streams for Telnet, Rsh and serial devices. Closing the transport unblocks reads. */
class StreamTtyConnector implements ManagedTtyConnector {
    private final String name;
    private final InputStreamReader reader;
    private final OutputStream output;
    private final Closeable transport;
    private final AtomicBoolean closing = new AtomicBoolean();
    private final CompletableFuture<Void> closed = new CompletableFuture<>();

    StreamTtyConnector(String name, InputStream input, OutputStream output, Closeable transport) {
        this.name = name;
        this.reader = new InputStreamReader(input, StandardCharsets.UTF_8);
        this.output = output;
        this.transport = transport;
    }

    @Override public String getName() { return name; }
    @Override public boolean isConnected() { return !closing.get(); }
    @Override public CompletableFuture<Void> closeFuture() { return closed; }
    @Override public void resize(TermSize size) { /* No PTY on Rsh or serial lines. */ }

    @Override public boolean ready() throws IOException {
        try {
            return isConnected() && reader.ready();
        } catch (IOException failure) {
            close();
            throw failure;
        }
    }

    @Override public int read(char[] buffer, int offset, int length) throws IOException {
        try {
            int count = reader.read(buffer, offset, length);
            if (count < 0) close();
            return count;
        } catch (IOException error) {
            if (closing.get()) return -1;
            close();
            throw error;
        }
    }

    @Override public void write(String text) throws IOException {
        write(text.getBytes(StandardCharsets.UTF_8));
    }

    @Override public void write(byte[] bytes) throws IOException {
        try {
            output.write(bytes);
            output.flush();
        } catch (IOException error) {
            close();
            throw error;
        }
    }

    @Override public int waitFor() throws InterruptedException {
        try {
            closed.get();
            return 0;
        } catch (ExecutionException error) {
            return 1;
        }
    }

    @Override public void close() {
        if (!closing.compareAndSet(false, true)) return;
        Thread.startVirtualThread(() -> {
            try {
                transport.close();
                closed.complete(null);
            } catch (Exception failure) {
                closed.completeExceptionally(failure);
            }
        });
    }
}
