package com.jlshell.terminal.support;

import com.fazecast.jSerialComm.SerialPort;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class SerialTerminal {
    private SerialTerminal() {}

    public static List<String> devices() {
        return Arrays.stream(SerialPort.getCommPorts())
                .map(port -> File.separatorChar == '\\' ? port.getSystemPortName() : port.getSystemPortPath())
                .distinct().sorted().toList();
    }

    public static ManagedTtyConnector open(String name, String device, Map<String, String> options) throws IOException {
        var settings = Settings.parse(options);
        // Do not treat an imported profile as permission to open arbitrary files or device nodes.
        String path = device;
        if (File.separatorChar == '\\') {
            if (!path.matches("(?i)COM[1-9][0-9]*")) throw new IllegalArgumentException();
        } else {
            path = Path.of(device).toRealPath().toString();
            if (!path.matches("/dev/(?:tty[^/]+|cu\\.[^/]+|rfcomm[0-9]+|pts/[0-9]+)")) {
                throw new IllegalArgumentException();
            }
        }
        var port = SerialPort.getCommPort(path);
        if (!port.setComPortParameters(settings.rate, settings.bits, settings.stop, settings.parity)
                || !port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 500, 0)
                || !port.openPort()) {
            throw new IOException("Serial port unavailable");
        }
        try {
            // Some drivers leave an idle read blocked after another thread closes the descriptor.
            // Retry idle timeouts below the UTF-8 decoder, keeping any partial character intact.
            var input = new FilterInputStream(port.getInputStreamWithSuppressedTimeoutExceptions()) {
                @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                    if (length == 0) return 0;
                    while (port.isOpen()) {
                        int count = super.read(bytes, offset, length);
                        if (count != 0) return count;
                    }
                    return -1;
                }
            };
            return new StreamTtyConnector(name, input, port.getOutputStream(), port::closePort);
        } catch (RuntimeException failure) {
            port.closePort();
            throw failure;
        }
    }

    record Settings(int rate, int bits, int stop, int parity) {
        static Settings parse(Map<String, String> options) {
            int rate = Integer.parseInt(options.getOrDefault("baudRate", "115200"));
            int bits = Integer.parseInt(options.getOrDefault("dataBits", "8"));
            if (rate <= 0 || bits < 5 || bits > 8) throw new IllegalArgumentException();
            int stop = switch (options.getOrDefault("stopBits", "1")) {
                case "1" -> SerialPort.ONE_STOP_BIT;
                case "1.5" -> SerialPort.ONE_POINT_FIVE_STOP_BITS;
                case "2" -> SerialPort.TWO_STOP_BITS;
                default -> throw new IllegalArgumentException();
            };
            int parity = switch (options.getOrDefault("parity", "none")) {
                case "none" -> SerialPort.NO_PARITY;
                case "odd" -> SerialPort.ODD_PARITY;
                case "even" -> SerialPort.EVEN_PARITY;
                case "mark" -> SerialPort.MARK_PARITY;
                case "space" -> SerialPort.SPACE_PARITY;
                default -> throw new IllegalArgumentException();
            };
            return new Settings(rate, bits, stop, parity);
        }
    }
}
