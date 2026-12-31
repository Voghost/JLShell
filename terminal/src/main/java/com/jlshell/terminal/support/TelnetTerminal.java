package com.jlshell.terminal.support;

import com.jediterm.core.util.TermSize;
import com.jlshell.core.model.ShellRequest;
import java.io.IOException;
import java.util.Arrays;
import org.apache.commons.net.telnet.EchoOptionHandler;
import org.apache.commons.net.telnet.InvalidTelnetOptionException;
import org.apache.commons.net.telnet.SuppressGAOptionHandler;
import org.apache.commons.net.telnet.TelnetClient;
import org.apache.commons.net.telnet.TelnetOption;
import org.apache.commons.net.telnet.TelnetOptionHandler;
import org.apache.commons.net.telnet.TerminalTypeOptionHandler;

/** The Telnet client handles IAC escaping and negotiation, including during normal reads. */
public final class TelnetTerminal {
    private TelnetTerminal() {}

    public static ManagedTtyConnector open(String name, String host, int port, ShellRequest request) throws IOException {
        var client = new TelnetClient(request.terminalType());
        var size = request.terminalSize();
        var window = new Window(size.columns(), size.rows());
        try {
            client.addOptionHandler(new TerminalTypeOptionHandler(request.terminalType(), true, false, true, false));
            client.addOptionHandler(new EchoOptionHandler(false, true, false, true));
            client.addOptionHandler(new SuppressGAOptionHandler(true, true, true, true));
            client.addOptionHandler(window);
        } catch (InvalidTelnetOptionException invalid) {
            throw new IllegalStateException(invalid);
        }
        client.setConnectTimeout(10_000);
        try {
            client.connect(host, port);
            client.setTcpNoDelay(true);
            return new StreamTtyConnector(name, client.getInputStream(), client.getOutputStream(), client::disconnect) {
                @Override public void write(byte[] bytes) throws IOException {
                    // JediTerm sends CR on Enter. Complete CR LF now, not at the next keypress.
                    if (bytes.length > 0 && bytes[bytes.length - 1] == '\r') {
                        bytes = Arrays.copyOf(bytes, bytes.length + 1);
                        bytes[bytes.length - 1] = '\n';
                    }
                    super.write(bytes);
                }

                @Override public void resize(TermSize next) {
                    window.size = next;
                    if (!isConnected() || !client.getLocalOptionState(TelnetOption.WINDOW_SIZE)) return;
                    try {
                        client.sendSubnegotiation(window.startSubnegotiationLocal());
                    } catch (IOException error) {
                        close();
                    }
                }
            };
        } catch (IOException | RuntimeException failure) {
            client.disconnect();
            throw failure;
        }
    }

    private static final class Window extends TelnetOptionHandler {
        private volatile TermSize size;

        Window(int columns, int rows) {
            super(TelnetOption.WINDOW_SIZE, true, false, true, false);
            size = new TermSize(columns, rows);
        }

        @Override public int[] startSubnegotiationLocal() {
            var current = size;
            int cols = current.getColumns();
            int rows = current.getRows();
            return new int[] {TelnetOption.WINDOW_SIZE, cols >> 8, cols & 255, rows >> 8, rows & 255};
        }
    }
}
