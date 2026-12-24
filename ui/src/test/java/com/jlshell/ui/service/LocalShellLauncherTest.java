package com.jlshell.ui.service;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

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
}
