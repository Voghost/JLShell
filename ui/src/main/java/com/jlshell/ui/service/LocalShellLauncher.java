package com.jlshell.ui.service;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

import com.jlshell.core.model.FontProfile;
import com.jlshell.core.model.SessionId;
import com.jlshell.core.service.FontProfileService;
import com.jlshell.core.shortcut.ShortcutRegistry;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.model.TerminalViewRequest;
import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.terminal.support.JlshellJediTermWidget;
import com.jlshell.terminal.support.JlshellSettingsProvider;
import com.jlshell.terminal.support.LocalShellTerminalViewHandle;
import com.jlshell.terminal.support.LocalShellTtyConnector;
import com.jlshell.terminal.support.SwingExecutors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 启动本地 Shell 终端。
 */
public class LocalShellLauncher {

    private static final Logger log = LoggerFactory.getLogger(LocalShellLauncher.class);

    private final FontProfileService fontProfileService;
    private final ExecutorService executorService;
    private final Function<String, String> i18n;
    private final Runnable awtFontReadyHook;
    private final ShortcutRegistry shortcutRegistry;
    private final java.util.Set<CompletableFuture<LocalShellTtyConnector>> nativeTerminals =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private boolean stopping;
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

    public CompletableFuture<TerminalViewHandle> launch(String displayName, TerminalViewRequest request) {
        TerminalViewRequest resolved = resolveRequest(request);
        boolean windows = java.io.File.separatorChar == '\\';
        String[] command = detectShell(windows, System.getenv("SHELL"));
        Charset charset = windows ? StandardCharsets.UTF_8 : null;
        log.info("Launching local shell for '{}': {} with charset={}", displayName, java.util.Arrays.toString(command), charset);
        return createOnEdt(displayName, resolved, () -> new LocalShellTtyConnector(displayName, command,
                resolved.shellRequest().terminalSize().columns(), resolved.shellRequest().terminalSize().rows(),
                executorService, charset));
    }

    /** Host-confirmed native CLI. Resolve the PTY off the EDT and track pending launches during shutdown. */
    public synchronized CompletableFuture<TerminalViewHandle> launchNativeCli(NativeCli cli, TerminalViewRequest request) {
        if (stopping) return CompletableFuture.failedFuture(new IllegalStateException("Shutdown"));
        var resolved = resolveRequest(request);
        var size = resolved.shellRequest().terminalSize();
        var opening = CompletableFuture.supplyAsync(() -> {
            try {
                return new LocalShellTtyConnector(cli.title(), cli.command().toArray(String[]::new),
                        size.columns(), size.rows(), executorService, StandardCharsets.UTF_8, cli.directory());
            } catch (java.io.IOException ex) {
                throw new CompletionException(ex);
            }
        }, executorService);
        nativeTerminals.add(opening);
        opening.thenCompose(LocalShellTtyConnector::closeFuture)
                .whenComplete((unused, error) -> nativeTerminals.remove(opening));
        return opening.thenCompose(connector -> createOnEdt(cli.title(), resolved, () -> connector)
                .whenComplete((handle, error) -> { if (error != null) connector.close(); }));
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
            String displayName, TerminalViewRequest request, java.util.concurrent.Callable<LocalShellTtyConnector> connector) {
        return SwingExecutors.supplyOnEdtAsync(() -> {
            try {
                awtFontReadyHook.run();
                int cols = request.shellRequest().terminalSize().columns();
                int rows = request.shellRequest().terminalSize().rows();
                JlshellSettingsProvider settingsProvider =
                        new JlshellSettingsProvider(
                                request.fontProfile(), request.colorScheme(), request.runtimeSettings(), shortcutRegistry,
                                () -> fontProfileService.activeProfile().size());
                settingsProvider.setHighlights(highlights);
                LocalShellTtyConnector ttyConnector = connector.call();
                JlshellJediTermWidget widget = JlshellJediTermWidget.create(
                        cols, rows, settingsProvider, i18n);
                widget.setTtyConnector(ttyConnector);
                widget.start();
                widget.refreshVisuals();
                return (TerminalViewHandle) new LocalShellTerminalViewHandle(
                        SessionId.randomId(), request.title(), widget, settingsProvider, ttyConnector);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        });
    }

    private TerminalViewRequest resolveRequest(TerminalViewRequest request) {
        TerminalViewRequest base = request == null ? new TerminalViewRequest(null, null, null, null) : request;
        FontProfile fontProfile = base.fontProfile() == null ? fontProfileService.activeProfile() : base.fontProfile();
        return base.withResolvedFontProfile(fontProfile);
    }
}
