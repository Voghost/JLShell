package com.jlshell.terminal.support;

import com.jediterm.core.util.TermSize;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

@DisabledOnOs(OS.WINDOWS)
class NativeCliTerminalTest {
    @TempDir Path dir;

    @Test @Timeout(10)
    void isolatedPtyUsesLocalWorkingDirectorySupportsResizeAndCloses() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var connector = new LocalShellTtyConnector("offline-test",
                    new String[]{"/bin/sh", "-c", "pwd -P; exec /bin/cat"},
                    80, 24, executor, StandardCharsets.UTF_8, dir);
            try {
                assertTrue(connector.privateTerminal());
                var read = executor.submit(() -> {
                    var line = new StringBuilder();
                    var buffer = new char[256];
                    while (line.indexOf("\n") < 0) {
                        int count = connector.read(buffer, 0, buffer.length);
                        if (count <= 0) break;
                        line.append(buffer, 0, count);
                    }
                    return line.toString().strip();
                });
                assertEquals(dir.toRealPath().toString(), read.get(3, TimeUnit.SECONDS));
                connector.resize(new TermSize(130, 39));
                assertTrue(connector.isConnected());
            } finally {
                connector.close();
                connector.closeFuture().get(3, TimeUnit.SECONDS);
                assertFalse(connector.isConnected());
            }
        }
    }
}
