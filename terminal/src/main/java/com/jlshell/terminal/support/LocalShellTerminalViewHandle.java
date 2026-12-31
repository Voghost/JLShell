package com.jlshell.terminal.support;

import com.jlshell.terminal.model.TerminalHistory;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import javax.swing.JComponent;

import com.jlshell.core.model.FontProfile;
import com.jlshell.core.model.SessionId;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.TerminalViewHandle;

/**
 * 本地 Shell 终端句柄。
 */
public class LocalShellTerminalViewHandle implements TerminalViewHandle {

    private final VisibleTerminalAccess terminalAccess;
    private final TerminalOutputHistory history;
    @Override public String historySnapshot() { return history == null ? "" : history.snapshot(); }
    @Override public void restoreScrollback(TerminalHistory transcript) { if (history != null) widget.restoreScrollback(transcript); }
    @Override public java.util.Optional<com.jlshell.plugin.api.host.TerminalAccess> terminalAccess() { return java.util.Optional.ofNullable(terminalAccess); }
    private final SessionId sessionId;
    private final String title;
    private final JlshellJediTermWidget widget;
    private final JlshellSettingsProvider settingsProvider;
    private final ManagedTtyConnector ttyConnector;

    public LocalShellTerminalViewHandle(
            SessionId sessionId,
            String title,
            JlshellJediTermWidget widget,
            JlshellSettingsProvider settingsProvider,
            ManagedTtyConnector ttyConnector
    ) {
        this.sessionId = sessionId;
        this.title = title;
        this.widget = widget;
        this.settingsProvider = settingsProvider;
        this.ttyConnector = ttyConnector;
        // Network and device terminals may accept passwords directly. Keep their input private.
        if (ttyConnector instanceof LocalShellTtyConnector local && !local.privateTerminal()) {
            this.history = new TerminalOutputHistory(widget.getTerminalTextBuffer());
            this.terminalAccess = new VisibleTerminalAccess(sessionId.toString(), widget, this::currentDirectory);
            local.eventSink(terminalAccess::publish);
        } else {
            this.history = null;
            this.terminalAccess = null;
        }
    }

    @Override public String selectedText() {
        return widget.liveSelection();
    }
    @Override public void textActions(java.util.function.Supplier<java.util.List<RefreshableTerminalPanel.PopupAction>> actions) {
        if(widget.getTerminalPanel() instanceof RefreshableTerminalPanel panel) panel.setExtensionActions(actions);
    }
    @Override
    public SessionId sessionId() {
        return sessionId;
    }

    @Override public String encodingName() { return ttyConnector.encodingName(); }
    @Override public long disconnectedAtMillis() { return ttyConnector.disconnectedAtMillis(); }

    /** Includes EOF and process exit, even when the tab stays open to display the last output. */
    public CompletableFuture<Void> termination() { return ttyConnector.closeFuture().copy(); }

    @Override
    public String title() {
        return title;
    }

    @Override
    public JComponent component() {
        return widget.getComponent();
    }

    @Override
    public void requestFocus() {
        SwingExecutors.runOnEdtAsync(() -> {
            widget.requestFocus();
            widget.requestFocusInWindow();
            widget.getTerminalPanel().requestFocus();
            widget.getTerminalPanel().requestFocusInWindow();
        });
    }

    @Override
    public CompletableFuture<Void> updateFontProfile(FontProfile fontProfile) {
        Objects.requireNonNull(fontProfile, "fontProfile must not be null");
        settingsProvider.updateFontProfile(fontProfile);
        return widget.requestVisualRefresh();
    }

    @Override
    public CompletableFuture<Void> updateColorScheme(TerminalColorScheme colorScheme) {
        Objects.requireNonNull(colorScheme, "colorScheme must not be null");
        settingsProvider.updateColorScheme(colorScheme);
        return widget.requestVisualRefresh();
    }

    @Override
    public CompletableFuture<Void> closeAsync() {
        if (terminalAccess != null) terminalAccess.close();
        ttyConnector.close();
        return SwingExecutors.runOnEdtAsync(() -> {
            widget.stop();
            widget.close();
        }).thenCompose(unused -> ttyConnector.closeFuture());
    }

    @Override
    public void sendStringToTerminal(String text) {
        if (text == null || text.isEmpty()) return;
        SwingExecutors.runOnEdtAsync(() -> {
            com.jediterm.terminal.TerminalStarter starter = widget.getTerminalStarter();
            if (starter != null) {
                starter.sendString(text, true);
            }
        });
    }

    @Override
    public java.awt.Point getCursorLocationInComponent() {
        if (widget.getTerminalPanel() instanceof RefreshableTerminalPanel rtp) {
            return javax.swing.SwingUtilities.convertPoint(
                    rtp,
                    rtp.getCursorLocationInComponent(),
                    widget.getComponent()
            );
        }
        return new java.awt.Point(0, 0);
    }
}
