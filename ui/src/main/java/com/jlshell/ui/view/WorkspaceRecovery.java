package com.jlshell.ui.view;

import com.google.gson.Gson;
import com.jlshell.core.service.SecureSettingsService;
import com.jlshell.terminal.model.TerminalHistory;
import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.model.WorkspacePage;
import com.jlshell.ui.model.WorkspaceTabs;
import com.jlshell.ui.swing.ProgramTab;
import com.jlshell.ui.swing.SwingSessionView;
import com.jlshell.ui.swing.SwingWorkbench;
import com.jlshell.ui.swing.WorkspaceLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.Timer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Only opaque profile references and bounded, display-only output cross the restart boundary. */
final class WorkspaceRecovery {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceRecovery.class);
    private static final String STORAGE_KEY = "workspace.open.v1";
    private static final String PAGE_KEY = "workspace.terminal.key";
    private static final Gson JSON = new Gson();
    // Read the original flat history once. Gson omits the null legacy field on subsequent saves.
    record Terminal(String key, String profileId, String history, String directory, TerminalHistory transcript) {
        Terminal {
            if (transcript == null) transcript = TerminalHistory.legacy(history);
            history = null;
        }
    }
    record Snapshot(List<Terminal> terminals, List<String> programs, WorkspaceLayout layout) {
        Snapshot {
            terminals = List.copyOf(terminals);
            programs = List.copyOf(programs);
        }
    }

    static final class OfflinePage extends WorkspacePage {
        final Terminal terminal;
        OfflinePage(ConnectionProfile profile, Terminal terminal) {
            super(profile.displayName());
            this.terminal = terminal;
            getProperties().put("connectionProfile", profile);
            bind(this);
        }
        void bind(WorkspacePage page) {
            page.getProperties().put(PAGE_KEY, terminal.key());
        }
    }

    private final SecureSettingsService settings;
    private final Timer periodic = new Timer(15000, e -> checkpoint());
    private final Timer changes = new Timer(500, e -> checkpoint());
    private SwingWorkbench view;
    private WorkspaceTabs tabs;
    private Set<WorkspacePage> closing;
    private boolean stopped;
    private CompletableFuture<Void> pending = CompletableFuture.completedFuture(null);
    private volatile Snapshot saved;

    WorkspaceRecovery(SecureSettingsService settings) {
        this.settings = settings;
        changes.setRepeats(false);
    }

    Snapshot read() {
        saved = settings.get(STORAGE_KEY).map(text -> JSON.fromJson(text, Snapshot.class)).orElse(null);
        return saved;
    }

    boolean stopped() { return stopped; }

    void start(SwingWorkbench view, WorkspaceTabs tabs, Set<WorkspacePage> closing) {
        if (stopped) return;
        this.view = view;
        this.tabs = tabs;
        this.closing = closing;
        periodic.start();
        changed();
    }

    void changed() {
        if (!stopped && view != null) changes.restart();
    }

    static String key(Object id) {
        if (id instanceof ProgramTab program) {
            String token = program.restoreId();
            return token == null || token.isBlank() ? null : "program:" + program.programId() + ":" + token;
        }
        if (!(id instanceof WorkspacePage page)) return null;
        var profile = MainWindow.connectionProfileForTab(page);
        if (profile == null || profile.id() == null || profile.id().isBlank()) return null;
        return (String) page.getProperties().computeIfAbsent(PAGE_KEY, unused -> "terminal:" + UUID.randomUUID());
    }

    private Snapshot capture() {
        var terminals = new ArrayList<Terminal>();
        var programs = new LinkedHashSet<String>();
        var views = view.workspaceViews();
        // A regular checkpoint must neither invent a disconnect nor force an idle workspace write.
        long shutdownAt = stopped ? System.currentTimeMillis() : 0;
        for (var page : tabs.pages()) {
            if (closing.contains(page)) continue;
            if (page instanceof ProgramTab program) {
                if (key(program) != null) programs.add(program.programId());
                continue;
            }
            if (page instanceof OfflinePage offline) {
                terminals.add(offline.terminal);
                continue;
            }
            String key = key(page);
            if (key == null) continue;
            TerminalHistory history = TerminalHistory.EMPTY;
            String directory = null;
            if (page instanceof SessionWorkspaceTab ssh) {
                if (views.get(page) instanceof SwingSessionView surface) history = surface.historySnapshot();
                var terminal = ssh.getTerminalWorkspaceView();
                if (terminal != null) directory = terminal.cwdProperty().get();
            } else if (page.getProperties().get("localHandle") instanceof TerminalViewHandle local) {
                var previous = (TerminalHistory) page.getProperties().getOrDefault("previousHistory", TerminalHistory.EMPTY);
                history = previous.append(local.historySnapshot()).disconnected(local.disconnectedAtMillis());
                directory = local.currentDirectory();
            } else continue;
            terminals.add(new Terminal(key, MainWindow.connectionProfileForTab(page).id(), null, directory,
                    history.disconnected(shutdownAt)));
        }
        var layout = view.captureWorkspace(id -> closing.contains(id) ? null : key(id));
        if (layout.navigationProgram() != null) programs.add(layout.navigationProgram());
        if (layout.activeProgram() != null) programs.add(layout.activeProgram());
        return new Snapshot(terminals, List.copyOf(programs), layout);
    }

    private void checkpoint() {
        if (view == null || view.workspaceRestoring()) return;
        try {
            enqueue(capture());
        } catch (RuntimeException error) {
            log.warn("Could not capture workspace ({})", error.getClass().getSimpleName());
        }
    }

    // A slow earlier checkpoint cannot supersede an explicit close or the final snapshot.
    CompletableFuture<Void> enqueue(Snapshot snapshot) {
        pending = pending.thenRunAsync(() -> {
            if (snapshot.equals(saved)) return;
            if (snapshot.terminals().isEmpty() && snapshot.programs().isEmpty()) settings.remove(STORAGE_KEY);
            else settings.set(STORAGE_KEY, JSON.toJson(snapshot));
            saved = snapshot;
        }).exceptionally(error -> {
            log.warn("Could not persist encrypted workspace ({})", error.getClass().getSimpleName());
            return null;
        });
        return pending;
    }

    CompletableFuture<Void> stop(SwingWorkbench workbench) {
        stopped = true;
        periodic.stop();
        changes.stop();
        checkpoint();
        return CompletableFuture.allOf(pending, workbench.flushProgramWorkspaces());
    }
}
