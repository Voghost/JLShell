package com.jlshell.terminal.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@DisabledOnOs(OS.WINDOWS)
@Timeout(10)
class LocalShellDisconnectTimeTest {
    @Test
    void recordsShellExitBeforeCleanupAndKeepsTheFirstTimestamp() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            long started = System.currentTimeMillis();
            var shell = new LocalShellTtyConnector("local", new String[]{"/bin/sh", "-c", "exit 0"}, 80, 24, executor);
            try {
                shell.closeFuture().get(3, TimeUnit.SECONDS);
                long ended = shell.disconnectedAtMillis();
                assertTrue(ended >= started && ended <= System.currentTimeMillis());
                assertFalse(shell.isConnected());
                shell.close();
                assertEquals(ended, shell.disconnectedAtMillis());
            } finally {
                shell.close();
            }
        }
    }

    @Test
    void recordsExplicitCloseOnlyForOrdinaryShells(@TempDir Path workdir) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (boolean isolated : new boolean[]{false, true}) {
                var shell = new LocalShellTtyConnector("local", new String[]{"/bin/cat"}, 80, 24,
                        executor, StandardCharsets.UTF_8, isolated ? workdir : null);
                try {
                    assertEquals(0, shell.disconnectedAtMillis());
                } finally {
                    shell.close();
                }
                long ended = shell.disconnectedAtMillis();
                assertEquals(isolated, ended == 0);
                shell.closeFuture().get(3, TimeUnit.SECONDS);
                assertEquals(ended, shell.disconnectedAtMillis());
            }
        }
    }
}
