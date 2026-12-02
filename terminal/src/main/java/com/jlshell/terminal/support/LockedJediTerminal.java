package com.jlshell.terminal.support;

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
