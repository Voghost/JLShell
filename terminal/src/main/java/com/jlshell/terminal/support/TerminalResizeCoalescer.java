package com.jlshell.terminal.support;

import java.awt.event.ComponentEvent;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import javax.swing.Timer;

/** EDT only. Deliver the first size immediately and keep at most one update per frame. */
final class TerminalResizeCoalescer {
    private static final long FRAME_NANOS = 16_000_000L;
    private final LongSupplier clock;
    private final Consumer<ComponentEvent> listener;
    private final Timer timer = new Timer(0, event -> flush());
    private ComponentEvent pending;
    private long lastDispatch;
    private boolean closed;

    TerminalResizeCoalescer(LongSupplier clock, Consumer<ComponentEvent> listener) {
        this.clock = clock;
        this.listener = listener;
        lastDispatch = clock.getAsLong() - FRAME_NANOS;
        timer.setRepeats(false);
    }

    void resize(ComponentEvent event) {
        if (closed) return;
        boolean scheduled = pending != null;
        pending = event;
        long remaining = FRAME_NANOS - (clock.getAsLong() - lastDispatch);
        if (remaining <= 0) {
            if (scheduled) timer.stop();
            flush();
        } else if (!scheduled) {
            // Keep the existing deadline during a drag. The listener reads the live
            // component bounds, so the trailing call always uses the final PTY size.
            timer.setInitialDelay((int) Math.ceilDiv(remaining, 1_000_000L));
            timer.start();
        }
    }

    private void flush() {
        ComponentEvent event = pending;
        if (event == null) return;
        pending = null;
        lastDispatch = clock.getAsLong();
        listener.accept(event);
    }

    void close() {
        closed = true;
        pending = null;
        timer.stop();
    }
}
