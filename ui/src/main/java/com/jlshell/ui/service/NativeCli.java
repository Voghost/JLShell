package com.jlshell.ui.service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** Only the host resolves a known interactive CLI. A plugin supplies neither executable nor arguments. */
public final class NativeCli {
    private final String title;
    private final Path directory;
    private final List<String> argv;

    private NativeCli(String title, Path directory, List<String> argv) {
        this.title = title;
        this.directory = directory;
        this.argv = argv;
    }

    public String title() { return title; }
    public Path directory() { return directory; }
    public String executable() { return argv.getLast(); }
    List<String> command() { return argv; }

    public static NativeCli resolve(String engine, String folder) throws IOException {
        var home = Path.of(System.getProperty("user.home"));
        boolean windows = File.separatorChar == '\\';
        return resolve(engine, folder, home, System.getenv(), windows, p ->
                Files.isRegularFile(p) && (windows || Files.isExecutable(p)));
    }

    static NativeCli resolve(String engine, String folder, Path home, Map<String, String> env,
                             boolean windows, Predicate<Path> exists) throws IOException {
        String title = switch (engine) {
            case "CLAUDE" -> "Claude Code";
            case "CODEX" -> "Codex CLI";
            default -> throw new IllegalArgumentException("Unsupported CLI");
        };
        Path directory = folder == null || folder.isBlank() ? home : Path.of(folder);
        if (!directory.isAbsolute() || unsafe(directory)) throw new IOException("Invalid local folder");
        directory = directory.toRealPath();
        if (!Files.isDirectory(directory) || unsafe(directory)) throw new IOException("Invalid local folder");
        var argv = command(engine, home, env, windows, exists);
        if (argv.stream().anyMatch(item -> unsafe(Path.of(item)))) throw new IOException("Invalid executable");
        return new NativeCli(title, directory, argv);
    }

    private static boolean unsafe(Path path) {
        return path.toString().codePoints().anyMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT);
    }

    private static List<String> command(String engine, Path home, Map<String, String> env,
                                        boolean windows, Predicate<Path> exists) throws IOException {
        String name = engine.toLowerCase(Locale.ROOT);
        String override = env.get("JLSHELL_AGENT_" + engine);
        Path explicit = override == null || override.isBlank() ? null : Path.of(override);
        if (explicit != null && (!explicit.isAbsolute() || explicit.getFileName() == null))
            throw new IOException("Invalid CLI override");
        var dirs = new LinkedHashSet<Path>();
        if (!windows) {
            if (explicit != null) {
                if (exists.test(explicit)) return List.of(explicit.toString());
                throw new IOException("CLI unavailable");
            }
            if ("CODEX".equals(engine)) {
                for (String bundled : List.of(
                        "/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex",
                        "/Applications/Codex.app/Contents/Resources/codex")) {
                    if (exists.test(Path.of(bundled))) return List.of(bundled);
                }
            }
            dirs.add(Path.of("/opt/homebrew/bin"));
            dirs.add(Path.of("/usr/local/bin"));
        }
        dirs.add(home.resolve(".local/bin"));
        for (String part : env.getOrDefault("PATH", "").split(windows ? ";" : ":")) {
            try {
                var path = Path.of(windows ? part.strip().replace("\"", "") : part);
                if (path.isAbsolute()) dirs.add(path);
            } catch (InvalidPathException ignored) { }
        }
        if (windows) {
            dirs.add(Path.of(env.getOrDefault("APPDATA", home.resolve("AppData/Roaming").toString())).resolve("npm"));
            dirs.add(Path.of(env.getOrDefault("LOCALAPPDATA", home.resolve("AppData/Local").toString())).resolve("Microsoft/WinGet/Links"));
            dirs.add(home.resolve("scoop/shims"));
            if (env.containsKey("NVM_SYMLINK")) dirs.add(Path.of(env.get("NVM_SYMLINK")));
            if (env.containsKey("ProgramFiles")) dirs.add(Path.of(env.get("ProgramFiles")).resolve("nodejs"));
            if (explicit != null) {
                String file = explicit.getFileName().toString().toLowerCase(Locale.ROOT);
                if (file.endsWith(".exe") && exists.test(explicit)) return List.of(explicit.toString());
                if (file.endsWith(".js") && exists.test(explicit)) return node(explicit, dirs, exists);
                if (!List.of(name, name + ".cmd", name + ".ps1").contains(file)) throw new IOException("Invalid CLI");
            }
        }
        for (Path dir : explicit == null ? dirs : List.of(explicit.getParent())) {
            if (!dir.isAbsolute()) continue;
            Path executable = dir.resolve(windows ? name + ".exe" : name);
            if (exists.test(executable)) return List.of(executable.toString());
            if (!windows) continue;
            // Resolve npm entry points without going through .cmd, a shell, or PowerShell.
            var modules = dir.resolve("node_modules");
            if ("CLAUDE".equals(engine)) {
                String arch = "aarch64".equalsIgnoreCase(System.getProperty("os.arch")) ? "arm64" : "x64";
                for (String pkg : List.of("claude-code", "claude-code-win32-" + arch)) {
                    Path exe = modules.resolve("@anthropic-ai/" + pkg + "/claude.exe");
                    if (exists.test(exe)) return List.of(exe.toString());
                }
            }
            var script = modules.resolve("CODEX".equals(engine) ? "@openai/codex/bin/codex.js" : "@anthropic-ai/claude-code/cli.js");
            if (exists.test(script)) return node(script, dirs, exists);
        }
        throw new IOException("CLI unavailable");
    }

    private static List<String> node(Path script, Iterable<Path> dirs, Predicate<Path> exists) throws IOException {
        for (Path dir : dirs) {
            var node = dir.resolve("node.exe");
            if (node.isAbsolute() && exists.test(node)) return List.of(node.toString(), script.toString());
        }
        throw new IOException("Node unavailable");
    }
}
