package com.jlshell.connectionpack.rdp;

import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** One synchronous native call per tab. Neither callbacks nor credentials escape the call. */
final class RdpNative {
    public interface Poll extends Callback {
        long invoke(int phase);
    }

    public interface Trust extends Callback {
        int invoke(Pointer der, int length);
    }

    public interface Draw extends Callback {
        int invoke(Pointer pixels, int width, int height, int left, int top, int right, int bottom);
    }

    public interface Bridge extends Library {
        int jlshell_rdp_run(String host, int port, String user, String domain, Pointer secret, int length,
                            Poll poll, Draw draw, Trust trust);
    }

    private static Bridge loaded;

    private RdpNative() {}

    static synchronized Bridge load() throws IOException {
        if (loaded != null) return loaded;
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = switch (System.getProperty("os.arch").toLowerCase(Locale.ROOT)) {
            case "aarch64", "arm64" -> "arm64";
            case "x86_64", "amd64" -> "x64";
            default -> throw new IOException("Unsupported RDP architecture");
        };
        String system = os.startsWith("windows") ? "win" : os.startsWith("mac") ? "mac" : "linux";
        String name = System.mapLibraryName("jlshell_rdp");
        String resource = "/rdp/" + system + "-" + arch + "/" + name;
        try (var in = RdpNative.class.getResourceAsStream(resource)) {
            if (in == null) throw new IOException("RDP native library missing");
            var dir = Files.createTempDirectory("jlshell-rdp-");
            var file = dir.resolve(name);
            dir.toFile().deleteOnExit();
            file.toFile().deleteOnExit();
            Files.copy(in, file);
            loaded = Native.load(file.toAbsolutePath().toString(), Bridge.class,
                    Map.of(Library.OPTION_STRING_ENCODING, StandardCharsets.UTF_8.name()));
            return loaded;
        }
    }

    static int run(String host, int port, String user, String domain, char[] password,
                   Poll poll, Draw draw, Trust trust) throws IOException {
        ByteBuffer encoded = null;
        try {
            if (password.length == 0 || password.length > 4096
                    || host.indexOf(0) >= 0 || user.indexOf(0) >= 0 || domain.indexOf(0) >= 0) return 1;
            var bridge = load();
            encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(password));
            Arrays.fill(password, '\0');
            int count = encoded.remaining();
            if (count == 0 || count > 4096) return 1;
            try (var secret = new Memory(count)) {
                try {
                    secret.write(0, encoded.array(), encoded.arrayOffset(), count);
                    Arrays.fill(encoded.array(), (byte) 0);
                    return bridge.jlshell_rdp_run(host, port, user, domain, secret, count, poll, draw, trust);
                } finally {
                    secret.clear();
                }
            }
        } finally {
            Arrays.fill(password, '\0');
            if (encoded != null) Arrays.fill(encoded.array(), (byte) 0);
        }
    }
}
