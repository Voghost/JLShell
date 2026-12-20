package com.jlshell.ui.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class NativeCliTest {
    @TempDir Path home;

    @Test @DisabledOnOs(OS.WINDOWS)
    void prefersDesktopCodexWithNoExtraArgumentsAndSupportsLocalFoldersWithSpaces() throws Exception {
        Path executable = Path.of("/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex");
        Path dir = Files.createDirectory(home.resolve("project with spaces"));
        var cli = NativeCli.resolve("CODEX", dir.toString(), home, Map.of(), false,
                Set.of(executable, Path.of("/opt/homebrew/bin/codex"))::contains);
        assertEquals(List.of(executable.toString()), cli.command());
        assertEquals(dir.toRealPath(), cli.directory());
        assertEquals("Codex CLI", cli.title());
    }

    @Test
    void windowsNpmLaunchesNodeDirectlyAndIgnoresShellShims() throws Exception {
        var bin = home.resolve("AppData/Roaming/npm");
        var node = home.resolve("node.exe");
        var script = bin.resolve("node_modules/@openai/codex/bin/codex.js");
        var cli = NativeCli.resolve("CODEX", null, home, Map.of("PATH", home.toString()), true,
                Set.of(node, script, bin.resolve("codex.cmd"))::contains);
        assertEquals(List.of(node.toString(), script.toString()), cli.command());
        assertEquals(home.toRealPath(), cli.directory());
        assertThrows(IOException.class, () -> NativeCli.resolve("CLAUDE", "", home, Map.of(), true,
                Set.of(bin.resolve("claude.cmd"))::contains));
    }

    @Test
    void rejectsUnknownEnginesArgumentsAndInvalidFolders() {
        assertThrows(IllegalArgumentException.class,
                () -> NativeCli.resolve("CODEX --help", null, home, Map.of(), false, p -> true));
        assertThrows(IOException.class,
                () -> NativeCli.resolve("CLAUDE", null, home, Map.of("JLSHELL_AGENT_CLAUDE", "claude --help"), false, p -> true));
        for (String dir : List.of("relative", home.resolve("missing").toString())) {
            assertThrows(IOException.class, () -> NativeCli.resolve("CLAUDE", dir, home, Map.of(), false, p -> true));
        }
    }
}
