package com.jlshell.ui.service;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalViewRequest;
import com.jlshell.ui.model.ConnectionProfile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

class LocalShellLauncherTest {
    @Test void windowsStartsPowerShellAndOtherNativeShellsWithoutUnixLoginFlag() {
        for (String shell : List.of("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe",
                "C:\\Program Files\\PowerShell\\7\\pwsh.exe", "PowerShell", "pwsh", "cmd.exe", "custom.exe")) {
            assertArrayEquals(new String[]{shell}, LocalShellLauncher.detectShell(true, shell));
            assertArrayEquals(new String[]{shell}, LocalShellLauncher.detectShell(true, " \"" + shell + "\" "));
        }
    }

    @Test void windowsDefaultsToCmdWhenShellIsUnset() {
        assertArrayEquals(new String[]{"cmd.exe"}, LocalShellLauncher.detectShell(true, null));
        assertArrayEquals(new String[]{"cmd.exe"}, LocalShellLauncher.detectShell(true, "  "));
        assertArrayEquals(new String[]{"cmd.exe"}, LocalShellLauncher.detectShell(true, "\"\""));
    }

    @Test void gitBashAndUnixShellsKeepLoginMode() {
        for (String shell : List.of("C:\\Program Files\\Git\\bin\\BASH.EXE", "C:/msys64/usr/bin/sh.exe", "zsh")) {
            assertArrayEquals(new String[]{shell, "-l"}, LocalShellLauncher.detectShell(true, shell));
        }
        assertArrayEquals(new String[]{"/bin/zsh", "-l"}, LocalShellLauncher.detectShell(false, "/bin/zsh"));
    }

    @Test void wslKeepsOptionalValuesAsSingleArguments() {
        assertEquals(List.of("wsl.exe"), LocalShellLauncher.wslCommand("wsl.exe", " ", null));
        assertEquals(List.of("wsl.exe", "--distribution", "Dev Linux", "--user", "dev"),
                LocalShellLauncher.wslCommand("wsl.exe", "Dev Linux", "dev"));
        assertEquals(List.of("wsl.exe", "--user", "dev"), LocalShellLauncher.wslCommand("wsl.exe", "", "dev"));
        for (String value : List.of("--unregister", "bad\nname", "quote\" -e", "bad\0option")) {
            assertThrows(IllegalArgumentException.class, () -> LocalShellLauncher.wslCommand("wsl.exe", value, ""));
            assertThrows(IllegalArgumentException.class, () -> LocalShellLauncher.wslCommand("wsl.exe", "", value));
        }
    }

    @Test @DisabledOnOs(OS.WINDOWS) @Timeout(10)
    void wslFailsOnUnsupportedSystemsWithoutFallingBackToALocalShell() {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var i18n = new I18nService(Locale.getDefault());
            var launcher = new LocalShellLauncher(null, executor, i18n);
            var opening = launcher.launch(profile(ConnectionType.WSL, "", 0), request());
            var error = assertThrows(CompletionException.class, opening::join);
            assertEquals(i18n.get("connection.wsl.unavailable"), error.getCause().getMessage());
        }
    }

    @Test @Timeout(10)
    void failedViewCreationClosesTheOpenedNetworkConnection() throws Exception {
        var loopback = InetAddress.getLoopbackAddress();
        try (var server = new ServerSocket(0, 1, loopback);
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(3000);
            var launcher = new LocalShellLauncher(null, executor, new I18nService(Locale.getDefault()), () -> {
                assertTrue(SwingUtilities.isEventDispatchThread());
                throw new IllegalStateException("view failed");
            });
            var profile = profile(ConnectionType.TELNET, loopback.getHostAddress(), server.getLocalPort());
            var opening = launcher.launch(profile, request());
            try (var peer = server.accept()) {
                peer.setSoTimeout(3000);
                var error = assertThrows(CompletionException.class, opening::join);
                assertEquals("view failed", error.getCause().getMessage());
                launcher.closeNativeClis().get(3, TimeUnit.SECONDS);
                assertTrue(peer.getInputStream().readNBytes(1024).length < 1024);
                assertEquals(-1, peer.getInputStream().read());
                assertThrows(CompletionException.class, () -> launcher.launch(profile, request()).join());
            }
        }
    }

    private static ConnectionProfile profile(ConnectionType type, String host, int port) {
        return new ConnectionProfile("profile", "test", host, port, "", null, null, "", "", false,
                null, type, null, null);
    }

    private static TerminalViewRequest request() {
        return new TerminalViewRequest("test", null, new FontProfile("Monospaced", 12, false, 1), null);
    }
}
