package com.jlshell.terminal.support;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.Questioner;
import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 将本地 Shell（通过 pty4j PTY）适配为 JediTerm TtyConnector。
 */
public class LocalShellTtyConnector implements ManagedTtyConnector {
    private volatile java.util.function.BiConsumer<com.jlshell.plugin.api.host.TerminalAccess.EventKind,String> eventSink = (kind,text) -> {};
    void eventSink(java.util.function.BiConsumer<com.jlshell.plugin.api.host.TerminalAccess.EventKind,String> sink) { eventSink = sink; }


    private static final Logger log = LoggerFactory.getLogger(LocalShellTtyConnector.class);

    private final String name;
    private final PtyProcess process;
    private final InputStreamReader reader;
    private final OutputStream outputStream;
    private final ExecutorService executorService;
    // Process exit, PTY EOF and explicit close can race. Keep the first observed time.
    private final AtomicLong disconnectedAt = new AtomicLong();
    private final AtomicBoolean closeStarted = new AtomicBoolean(false);
    private final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    private final Charset writeCharset;
    private final boolean privateTerminal;

    @Override public String encodingName() { return writeCharset.name(); }
    boolean privateTerminal() { return privateTerminal; }
    @Override public long disconnectedAtMillis() { return privateTerminal ? 0 : disconnectedAt.get(); }

    public LocalShellTtyConnector(String name, String[] command, int columns, int rows,
                                   ExecutorService executorService) throws IOException {
        this(name, command, columns, rows, executorService, null);
    }

    public LocalShellTtyConnector(String name, String[] command, int columns, int rows,
                                   ExecutorService executorService, Charset charset) throws IOException {
        this(name, command, columns, rows, executorService, charset, null);
    }

    /** A native CLI has a dedicated working directory, PTY and lifetime. No shell or stdin injection. */
    public LocalShellTtyConnector(String name, String[] command, int columns, int rows,
                                 ExecutorService executorService, Charset charset, Path workingDirectory) throws IOException {
        this(name, command, columns, rows, executorService, charset, workingDirectory, false);
    }

    /** A client can exit before the EDT creates its tab. Let JediTerm drain final output until EOF. */
    public static LocalShellTtyConnector client(String name, String[] command, int columns, int rows,
                                                ExecutorService executor) throws IOException {
        return new LocalShellTtyConnector(name, command, columns, rows, executor, StandardCharsets.UTF_8,
                Path.of(System.getProperty("user.home")), true);
    }

    private LocalShellTtyConnector(String name, String[] command, int columns, int rows,
                                   ExecutorService executorService, Charset charset, Path workingDirectory,
                                   boolean drainOutput) throws IOException {
        this.name = name;
        this.executorService = executorService;
        this.privateTerminal = workingDirectory != null;
        this.writeCharset = charset != null ? charset : StandardCharsets.UTF_8;

        Map<String, String> env = new HashMap<>(System.getenv());
        env.put("TERM", "xterm-256color");

        var builder = new PtyProcessBuilder();
        if (privateTerminal) {
            builder.setDirectory(workingDirectory.toString());
            env.put("PWD", workingDirectory.toString());
            env.remove("CLAUDECODE");
            if (java.io.File.separatorChar == '/') {
                String path = env.getOrDefault("PATH", "/usr/bin:/bin");
                env.put("PATH", path + ":/opt/homebrew/bin:/usr/local/bin:" + System.getProperty("user.home") + "/.local/bin");
            } else {
                builder.setUseWinConPty(true);
            }
        }
        this.process = builder
                .setCommand(command)
                .setUnixOpenTtyToPreserveOutputAfterTermination(drainOutput)
                .setEnvironment(env)
                .setInitialColumns(columns)
                .setInitialRows(rows)
                .setConsole(false)
                .start();

        Charset readCharset = charset != null ? charset : StandardCharsets.UTF_8;
        this.reader = new InputStreamReader(process.getInputStream(), readCharset);
        this.outputStream = process.getOutputStream();
        if (drainOutput) return;

        // Watch for process exit
        Runnable watch = () -> {
            try {
                process.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                markDisconnected();
            }
        };
        if (privateTerminal) Thread.startVirtualThread(watch);
        else executorService.submit(watch);
    }

    @Override
    public int read(char[] buffer, int offset, int length) throws IOException {
        try {
            int read = reader.read(buffer, offset, length);
            if (read < 0) markDisconnected();
            if (read > 0) eventSink.accept(com.jlshell.plugin.api.host.TerminalAccess.EventKind.OUTPUT,new String(buffer,offset,read));
            return read;
        } catch (IOException e) {
            markDisconnected();
            throw e;
        }
    }

    @Override
    public void write(byte[] bytes) throws IOException {
        try {
            outputStream.write(bytes);
            outputStream.flush();
            eventSink.accept(com.jlshell.plugin.api.host.TerminalAccess.EventKind.INPUT,new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            markDisconnected();
            throw e;
        }
    }

    @Override
    public void write(String string) throws IOException {
        write(string.getBytes(writeCharset));
    }

    @Override
    public boolean isConnected() {
        return disconnectedAt.get() == 0 && process.isAlive();
    }

    @Override
    public void resize(TermSize termSize) {
        try {
            process.setWinSize(new com.pty4j.WinSize(termSize.getColumns(), termSize.getRows()));
        } catch (Exception e) {
            log.debug("PTY resize failed for {}", name, e);
        }
    }

    @Override
    public int waitFor() throws InterruptedException {
        try {
            closeFuture.join();
            return process.exitValue();
        } catch (Exception e) {
            if (e instanceof InterruptedException ie) throw ie;
            return 1;
        }
    }

    @Override
    public boolean ready() throws IOException {
        return reader.ready();
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public void close() {
        if (!closeStarted.compareAndSet(false, true)) return;
        disconnectedAt.compareAndSet(0, System.currentTimeMillis());
        if (privateTerminal) {
            Thread.startVirtualThread(this::stopCli);
            return;
        }
        CompletableFuture.runAsync(() -> {
            process.destroy();
            closeFuture.complete(null);
        }, executorService);
    }

    private void stopCli() {
        try {
            if (process.isAlive()) {
                process.destroy();
                if (!process.waitFor(600, java.util.concurrent.TimeUnit.MILLISECONDS)) process.destroyForcibly();
            }
        } catch (InterruptedException ex) {
            if (process.isAlive()) process.destroyForcibly();
            Thread.currentThread().interrupt();
        } finally {
            try { outputStream.close(); } catch (IOException ignored) { }
            try { reader.close(); } catch (IOException ignored) { }
            closeFuture.complete(null);
        }
    }

    @Override
    public boolean init(Questioner questioner) {
        return true;
    }

    public CompletableFuture<Void> closeFuture() {
        return closeFuture;
    }

    private void markDisconnected() {
        disconnectedAt.compareAndSet(0, System.currentTimeMillis());
        if (privateTerminal) {
            close();
            return;
        }
        if (!closeStarted.get()) {
            closeFuture.complete(null);
        }
    }
}
