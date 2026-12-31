package com.jlshell.ui.service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.FontProfile;
import com.jlshell.core.model.SessionId;
import com.jlshell.core.service.FontProfileService;
import com.jlshell.core.shortcut.ShortcutRegistry;
import com.jlshell.terminal.model.TerminalViewRequest;
import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.terminal.support.JlshellJediTermWidget;
import com.jlshell.terminal.support.JlshellSettingsProvider;
import com.jlshell.terminal.support.LocalShellTerminalViewHandle;
import com.jlshell.terminal.support.LocalShellTtyConnector;
import com.jlshell.terminal.support.ManagedTtyConnector;
import com.jlshell.terminal.support.RshTerminal;
import com.jlshell.terminal.support.SerialTerminal;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.terminal.support.TelnetTerminal;
import com.jlshell.ui.model.ConnectionProfile;

/**
 * 后台打开非 SSH 终端，只有视图创建在 EDT 执行。
 */
public class LocalShellLauncher {

    private final FontProfileService fontProfileService;
    private final ExecutorService executorService;
    private final Function<String, String> i18n;
    private final Runnable awtFontReadyHook;
    private final ShortcutRegistry shortcutRegistry;
    private final java.util.Set<CompletableFuture<ManagedTtyConnector>> nativeTerminals =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean stopping;
    private com.jlshell.terminal.service.TerminalHighlightService highlights;
    public void setHighlights(com.jlshell.terminal.service.TerminalHighlightService highlights) { this.highlights = highlights; }


    public LocalShellLauncher(
            FontProfileService fontProfileService,
            ExecutorService executorService,
            I18nService i18nService
    ) {
        this(fontProfileService, executorService, i18nService, () -> {}, null);
    }

    public LocalShellLauncher(
            FontProfileService fontProfileService,
            ExecutorService executorService,
            I18nService i18nService,
            Runnable awtFontReadyHook
    ) {
        this(fontProfileService, executorService, i18nService, awtFontReadyHook, null);
    }

    public LocalShellLauncher(
            FontProfileService fontProfileService,
            ExecutorService executorService,
            I18nService i18nService,
            Runnable awtFontReadyHook,
            ShortcutRegistry shortcutRegistry
    ) {
        this.fontProfileService = fontProfileService;
        this.executorService = executorService;
        this.i18n = i18nService::get;
        this.awtFontReadyHook = awtFontReadyHook != null ? awtFontReadyHook : () -> {};
        this.shortcutRegistry = shortcutRegistry;
    }

    /** Enumerating OS devices can block, so callers must use a worker thread. */
    public static List<String> serialPorts() {
        return SerialTerminal.devices();
    }

    public CompletableFuture<TerminalViewHandle> launch(ConnectionProfile profile, TerminalViewRequest request) {
        if (profile.connectionType() == ConnectionType.LOCAL_SHELL) return launch(profile.displayName(), request);
        var resolved = resolveRequest(request);
        return open(resolved, profile.connectionType() == ConnectionType.RSH, () -> {
            String name = profile.displayName();
            String host = profile.host() == null ? "" : profile.host().strip();
            if (profile.connectionType() != ConnectionType.WSL && host.isEmpty()) throw new IllegalArgumentException();
            if ((profile.connectionType() == ConnectionType.TELNET || profile.connectionType() == ConnectionType.RSH)
                    && (profile.port() < 1 || profile.port() > 65535)) throw new IllegalArgumentException();
            return switch (profile.connectionType()) {
                case TELNET -> TelnetTerminal.open(name, host, profile.port(), resolved.shellRequest());
                case RSH -> RshTerminal.open(name, host, profile.port(), profile.username(), profile.options());
                case SERIAL -> {
                    try {
                        yield SerialTerminal.open(name, host, profile.options());
                    } catch (LinkageError | IOException | RuntimeException failure) {
                        throw new IOException(i18n.apply("connection.serial.unavailable"), failure);
                    }
                }
                case WSL -> {
                    String root = System.getenv("SystemRoot");
                    if (File.separatorChar != '\\' || root == null) throw new IOException(i18n.apply("connection.wsl.unavailable"));
                    var wsl = Path.of(root, "System32", "wsl.exe");
                    if (!Files.isRegularFile(wsl)) throw new IOException(i18n.apply("connection.wsl.unavailable"));
                    yield client(name, wslCommand(wsl.toString(), host, profile.username()), resolved);
                }
                default -> throw new IllegalArgumentException();
            };
        });
    }

    static List<String> wslCommand(String executable, String distro, String user) {
        var argv = new ArrayList<String>();
        argv.add(executable);
        wslOption(argv, "--distribution", distro);
        wslOption(argv, "--user", user);
        return List.copyOf(argv);
    }

    private static void wslOption(List<String> argv, String flag, String value) {
        if (value == null || value.isBlank()) return;
        String argument = value.strip();
        if (argument.length() > 255 || argument.startsWith("-") || argument.contains("\"")
                || argument.contains("\\") || argument.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        argv.add(flag);
        argv.add(argument);
    }

    public CompletableFuture<TerminalViewHandle> launch(String displayName, TerminalViewRequest request) {
        var resolved = resolveRequest(request);
        return open(resolved, false, () -> pty(displayName,
                List.of(detectShell(File.separatorChar == '\\', System.getenv("SHELL"))), resolved, null));
    }

    public CompletableFuture<TerminalViewHandle> launchNativeCli(NativeCli cli, TerminalViewRequest request) {
        var resolved = resolveRequest(request);
        return open(resolved, false, () -> pty(cli.title(), cli.command(), resolved, cli.directory()));
    }

    private LocalShellTtyConnector client(String title, List<String> argv, TerminalViewRequest request)
            throws IOException {
        var size = request.shellRequest().terminalSize();
        return LocalShellTtyConnector.client(title, argv.toArray(String[]::new), size.columns(), size.rows(), executorService);
    }

    private LocalShellTtyConnector pty(String title, List<String> argv, TerminalViewRequest request, Path directory)
            throws IOException {
        var size = request.shellRequest().terminalSize();
        return new LocalShellTtyConnector(title, argv.toArray(String[]::new), size.columns(), size.rows(),
                executorService, StandardCharsets.UTF_8, directory);
    }

    private synchronized CompletableFuture<TerminalViewHandle> open(TerminalViewRequest request, boolean unixLines,
                                                                   Callable<ManagedTtyConnector> factory) {
        if (stopping) return CompletableFuture.failedFuture(new IllegalStateException("Shutdown"));
        var result = new CompletableFuture<TerminalViewHandle>();
        var opening = CompletableFuture.supplyAsync(() -> {
            try {
                if (stopping || result.isCancelled()) throw new CancellationException();
                return factory.call();
            } catch (RshTerminal.ReservedPortUnavailable error) {
                throw new CompletionException(new IOException(i18n.apply("connection.rsh.reservedPort"), error));
            } catch (RshTerminal.Rejected error) {
                throw new CompletionException(new IOException(i18n.apply("connection.rsh.denied"), error));
            } catch (IllegalArgumentException error) {
                throw new CompletionException(new IOException(i18n.apply("connection.invalidSettings"), error));
            } catch (Exception error) {
                throw new CompletionException(error);
            }
        }, executorService);
        nativeTerminals.add(opening);
        opening.thenCompose(ManagedTtyConnector::closeFuture)
                .whenComplete((unused, error) -> nativeTerminals.remove(opening));
        opening.thenCompose(connector -> createOnEdt(request, connector, unixLines)
                .whenComplete((handle, error) -> { if (error != null) connector.close(); }))
                .whenComplete((handle, error) -> {
                    if (error != null) result.completeExceptionally(error);
                    else if (!result.complete(handle)) handle.closeAsync();
                });
        return result;
    }

    public synchronized CompletableFuture<Void> closeNativeClis() {
        stopping = true;
        return CompletableFuture.allOf(nativeTerminals.stream().map(opening -> opening.thenCompose(connector -> {
            connector.close();
            return connector.closeFuture();
        })).toArray(CompletableFuture<?>[]::new));
    }

    static String[] detectShell(boolean windows, String shellEnv) {
        if (windows) {
            if (shellEnv == null || shellEnv.isBlank()) return new String[]{"cmd.exe"};
            String shell = shellEnv.strip();
            if (shell.length() > 1 && shell.startsWith("\"") && shell.endsWith("\"")) {
                shell = shell.substring(1, shell.length() - 1);
                if (shell.isBlank()) return new String[]{"cmd.exe"};
            }
            // Windows PowerShell treats -l as a command. Only request login mode
            // for Unix shells such as Git Bash, keeping the executable a single argument.
            int separator = Math.max(shell.lastIndexOf('\\'), shell.lastIndexOf('/'));
            String name = shell.substring(separator + 1).toLowerCase(Locale.ROOT);
            if (name.endsWith(".exe")) name = name.substring(0, name.length() - 4);
            return switch (name) {
                case "bash", "sh", "zsh", "fish", "ksh", "dash" -> new String[]{shell, "-l"};
                default -> new String[]{shell};
            };
        }
        if (shellEnv != null && !shellEnv.isBlank()) return new String[]{shellEnv, "-l"};
        for (String shell : List.of("/bin/zsh", "/bin/bash", "/bin/sh")) {
            if (new java.io.File(shell).exists()) {
                return new String[]{shell, "-l"};
            }
        }
        return new String[]{"/bin/sh"};
    }

    private CompletableFuture<TerminalViewHandle> createOnEdt(
            TerminalViewRequest request, ManagedTtyConnector connector, boolean unixLines) {
        return SwingExecutors.supplyOnEdtAsync(() -> {
            if (stopping) throw new CancellationException();
            awtFontReadyHook.run();
            var size = request.shellRequest().terminalSize();
            var settings = new JlshellSettingsProvider(request.fontProfile(), request.colorScheme(),
                    request.runtimeSettings(), shortcutRegistry, () -> fontProfileService.activeProfile().size());
            settings.setHighlights(highlights);
            var widget = JlshellJediTermWidget.create(size.columns(), size.rows(), settings, i18n);
            widget.setTtyConnector(connector);
            if (unixLines) widget.getTerminal().setModeEnabled(com.jediterm.terminal.TerminalMode.AutoNewLine, true);
            widget.start();
            widget.refreshVisuals();
            return new LocalShellTerminalViewHandle(SessionId.randomId(), request.title(), widget, settings, connector);
        });
    }

    private TerminalViewRequest resolveRequest(TerminalViewRequest request) {
        TerminalViewRequest base = request == null ? new TerminalViewRequest(null, null, null, null) : request;
        FontProfile fontProfile = base.fontProfile() == null ? fontProfileService.activeProfile() : base.fontProfile();
        return base.withResolvedFontProfile(fontProfile);
    }
}
