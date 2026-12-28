package com.jlshell.terminal.support;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import javax.swing.JComponent;

import com.jlshell.core.model.FontProfile;
import com.jlshell.core.model.SessionId;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.plugin.api.lifecycle.Registration;

/**
 * JediTerm 终端句柄默认实现。
 */
public class DefaultTerminalViewHandle implements TerminalViewHandle {

    private final VisibleTerminalAccess terminalAccess;
    private final TerminalOutputHistory history;
    @Override public String historySnapshot() { return history.snapshot(); }
    @Override public java.util.Optional<com.jlshell.plugin.api.host.TerminalAccess> terminalAccess() { return java.util.Optional.of(terminalAccess); }
    private final SessionId sessionId;
    private final String title;
    private final JlshellJediTermWidget widget;
    private final JlshellSettingsProvider settingsProvider;
    private final ShellTtyConnector ttyConnector;
    private final AtomicBoolean closeStarted = new AtomicBoolean(false);
    private final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    public DefaultTerminalViewHandle(
            SessionId sessionId,
            String title,
            JlshellJediTermWidget widget,
            JlshellSettingsProvider settingsProvider,
            ShellTtyConnector ttyConnector
    ) {
        this.sessionId = sessionId;
        this.title = title;
        this.widget = widget;
        this.history = new TerminalOutputHistory(widget.getTerminalTextBuffer());
        this.terminalAccess = new VisibleTerminalAccess(sessionId.toString(), widget, this::currentDirectory);
        this.settingsProvider = settingsProvider;
        this.ttyConnector = ttyConnector;
        ttyConnector.eventSink(terminalAccess::publish);
        terminalAccess.shellReadiness(ttyConnector::shellReady);
        terminalAccess.trackingSupport(ttyConnector::commandTrackingSupported);
    }

    @Override public String selectedText() {
        var buffer=widget.getTerminalTextBuffer(); buffer.lock();
        try { var selection=widget.getTerminalPanel().getSelection();
            return selection==null ? "" : com.jediterm.terminal.model.SelectionUtil.getSelectionText(selection,buffer);
        } finally { buffer.unlock(); }
    }
    @Override public void textActions(java.util.function.Supplier<java.util.List<RefreshableTerminalPanel.PopupAction>> actions) {
        if(widget.getTerminalPanel() instanceof RefreshableTerminalPanel panel) panel.setExtensionActions(actions);
    }
    @Override
    public SessionId sessionId() {
        return sessionId;
    }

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
        // 焦点操作异步交给 EDT，避免阻塞发起操作的业务线程。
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
        return closeInternal(true);
    }

    public CompletableFuture<Void> closeAfterDisconnectAsync() {
        return closeInternal(false);
    }

    private CompletableFuture<Void> closeInternal(boolean userInitiated) {
        if (!closeStarted.compareAndSet(false, true)) {
            return closeFuture;
        }

        terminalAccess.close();
        if (userInitiated) {
            ttyConnector.close();
        } else {
            ttyConnector.closeAfterDisconnect();
        }
        SwingExecutors.runOnEdtAsync(() -> {
            widget.stop();
            widget.close();
        }).thenCompose(unused -> ttyConnector.closeFuture())
                .whenComplete((unused, throwable) -> {
                    if (throwable != null) {
                        closeFuture.completeExceptionally(throwable);
                    } else {
                        closeFuture.complete(null);
                    }
                });
        return closeFuture;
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
    public void sendStringToTerminalSilently(String text) {
        if (text == null || text.isEmpty()) return;
        // 必须先注册过滤目标，再把输入交给 EDT，避免远端快速回显造成竞态。
        ttyConnector.suppressNextEcho(text);
        sendStringToTerminal(text);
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

    @Override
    public String currentDirectory() {
        return ttyConnector.currentDirectory();
    }

    @Override
    public Registration onDirectoryChanged(Consumer<String> listener) {
        return ttyConnector.onDirectoryChanged(listener);
    }

    /** 注册连接断开回调，回调在 Swing EDT 执行。 */
    public void setOnDisconnected(Consumer<ShellTtyConnector.DisconnectReason> callback) {
        ttyConnector.setOnDisconnected(callback);
    }

    /** 返回是否已连接。 */
    public boolean isConnected() {
        return ttyConnector.isConnected();
    }
}
