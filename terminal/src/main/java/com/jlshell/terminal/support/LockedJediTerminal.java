package com.jlshell.terminal.support;

import com.jlshell.terminal.model.TerminalHistory;
import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.RequestOrigin;
import com.jediterm.terminal.TerminalDisplay;
import com.jediterm.terminal.model.JediTerminal;
import com.jediterm.terminal.model.StoredCursor;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;

/**
 * JediTerm 3.76's getLine/getCharAt may append missing screen rows to its ArrayDeque.
 * Cursor operations that use them need the same buffer lock as output, resize and paint.
 */
final class LockedJediTerminal extends JediTerminal {
    private final TerminalTextBuffer buffer;
    private RestoredScrollback restored;

    LockedJediTerminal(TerminalDisplay display, TerminalTextBuffer buffer, StyleState style) {
        super(display, buffer, style);
        this.buffer = buffer;
    }

    private void withBufferLock(Runnable action) {
        // JediTerminal calls reset(true) from its constructor, before this field is assigned.
        // That initial reset is confined to the constructing thread.
        if (buffer == null) {
            action.run();
            return;
        }
        buffer.lock();
        try { action.run(); }
        finally { buffer.unlock(); }
    }

    int restoreScrollback(TerminalHistory transcript) {
        var prefix = new RestoredScrollback(transcript, ambiguousCharsAreDoubleWidth());
        buffer.lock();
        try {
            if (restored != null) restored.detach();
            restored = prefix;
            restored.prepend(buffer);
            return buffer.getHistoryLinesCount();
        } finally { buffer.unlock(); }
    }

    boolean hasRestoredScrollback() {
        return restored != null;
    }

    int liveHistoryCount() {
        return restored == null ? buffer.getHistoryLinesCount() : restored.liveCount(buffer.getHistoryLinesStorage());
    }

    private void reflowLiveRows(Runnable action) {
        if (restored != null && !restored.detach()) restored = null;
        try { action.run(); }
        finally { if (restored != null) restored.prepend(buffer); }
    }

    @Override public void resize(TermSize size, RequestOrigin origin) {
        withBufferLock(() -> {
            if (restored != null && !buffer.isUsingAlternateBuffer() && size.getColumns() != buffer.getWidth()) {
                reflowLiveRows(() -> super.resize(size, origin));
            } else super.resize(size, origin);
        });
    }

    @Override public void useAlternateBuffer(boolean enabled) {
        withBufferLock(() -> {
            // JediTerm also reflows the saved primary screen when leaving a resized full-screen app.
            if (restored != null && !enabled && buffer.isUsingAlternateBuffer()) {
                reflowLiveRows(() -> super.useAlternateBuffer(false));
            } else super.useAlternateBuffer(enabled);
        });
    }

    @Override public void horizontalTab() { withBufferLock(super::horizontalTab); }
    @Override public void backspace() { withBufferLock(super::backspace); }
    @Override public void cursorForward(int count) { withBufferLock(() -> super.cursorForward(count)); }
    @Override public void cursorBackward(int count) { withBufferLock(() -> super.cursorBackward(count)); }
    @Override public void linePositionAbsolute(int row) { withBufferLock(() -> super.linePositionAbsolute(row)); }
    @Override public void setX(int column) { withBufferLock(() -> super.setX(column)); }
    @Override public void setY(int row) { withBufferLock(() -> super.setY(row)); }
    @Override public void restoreCursor(StoredCursor cursor) { withBufferLock(() -> super.restoreCursor(cursor)); }
    @Override public void writeUnwrappedString(String text) { withBufferLock(() -> super.writeUnwrappedString(text)); }
    @Override public void reset(boolean fullReset) { withBufferLock(() -> super.reset(fullReset)); }
}
