package com.jlshell.terminal.support;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.channels.Channels;
import java.nio.channels.Pipe;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** BSD remote shell. Request a single channel for stdout/stderr, with no callback listener. */
public final class RshTerminal {
    private static final int TIMEOUT = 10_000;
    private static final String SHELL = "exec /bin/sh -i";

    private RshTerminal() {}

    public static ManagedTtyConnector open(String name, String host, int port, String username,
                                           Map<String, String> options) throws IOException {
        var address = new InetSocketAddress(host, port);
        Socket socket = bindReservedPort();
        try {
            socket.connect(address, TIMEOUT);
            socket.setSoTimeout(TIMEOUT);
            var terminal = start(name, socket, username, options);
            socket.setSoTimeout(0);
            return terminal;
        } catch (IOException | RuntimeException failure) {
            socket.close();
            throw failure;
        }
    }

    private static Socket bindReservedPort() throws ReservedPortUnavailable {
        // Bind first: only retry local address conflicts, never a rejected or timed-out connection.
        for (int port = 1023; port >= 512; port--) {
            var socket = new Socket();
            try {
                socket.bind(new InetSocketAddress(port));
                return socket;
            } catch (IOException error) {
                try { socket.close(); } catch (IOException ignored) { }
                if (!(error instanceof BindException)) break;
            }
        }
        throw new ReservedPortUnavailable();
    }

    static ManagedTtyConnector start(String name, Socket socket, String username,
                                     Map<String, String> options) throws IOException {
        String local = checked(options.get("localUser"), System.getProperty("user.name"), 255);
        String remote = checked(username, local, 255);
        String command = checked(options.get("command"), SHELL, 8192);
        var output = socket.getOutputStream();
        var input = socket.getInputStream();
        output.write(("\0" + local + "\0" + remote + "\0" + command + "\0").getBytes(StandardCharsets.UTF_8));
        output.flush();
        if (input.read() != 0) throw new Rejected();
        if (!SHELL.equals(command)) return new StreamTtyConnector(name, input, output, socket);

        // Rsh has no remote PTY. For the default shell, provide local editing and echo, then
        // send complete LF-terminated lines. Custom commands retain the raw duplex stream.
        var pipe = Pipe.open();
        var display = Channels.newOutputStream(pipe.sink());
        Thread.startVirtualThread(() -> {
            try (display) {
                input.transferTo(display);
            } catch (IOException ignored) {
                // Closing the display produces EOF for JediTerm, which closes the socket.
            }
        });
        return new StreamTtyConnector(name, Channels.newInputStream(pipe.source()), output, () -> {
            try (socket) { pipe.source().close(); }
        }) {
            private final StringBuilder line = new StringBuilder();

            @Override public void write(byte[] bytes) throws IOException {
                String text = new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n");
                try {
                    for (int index = 0; index < text.length();) {
                        int ch = text.codePointAt(index);
                        index += Character.charCount(ch);
                        switch (ch) {
                            case '\r', '\n' -> {
                                display.write('\n');
                                super.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                                line.setLength(0);
                            }
                            case 8, 127 -> {
                                if (!line.isEmpty()) {
                                    line.setLength(line.offsetByCodePoints(line.length(), -1));
                                    display.write(new byte[]{8, 32, 8});
                                }
                            }
                            case 3 -> {
                                line.setLength(0);
                                display.write("^C\n".getBytes(StandardCharsets.UTF_8));
                            }
                            case 4 -> {
                                if (line.isEmpty()) socket.shutdownOutput();
                                else {
                                    super.write(line.toString().getBytes(StandardCharsets.UTF_8));
                                    line.setLength(0);
                                }
                            }
                            case 27 -> { return; }
                            default -> {
                                if (!Character.isISOControl(ch) || ch == '\t') {
                                    // Never execute a silently truncated pasted command.
                                    if (line.length() >= 65536) throw new IOException("Rsh input line too long");
                                    line.appendCodePoint(ch);
                                    display.write(Character.toString(ch).getBytes(StandardCharsets.UTF_8));
                                }
                            }
                        }
                    }
                } catch (IOException error) {
                    close();
                    throw error;
                }
            }
        };
    }

    private static String checked(String value, String fallback, int limit) {
        String result = value == null || value.isBlank() ? fallback : value.strip();
        if (result == null || result.isBlank() || result.length() > limit
                || result.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
        return result;
    }

    public static final class ReservedPortUnavailable extends BindException { }

    /** Do not propagate an untrusted remote error string (or the submitted command) to the UI. */
    public static final class Rejected extends SocketException { }
}
