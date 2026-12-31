package com.jlshell.terminal.support;

import com.jediterm.terminal.TtyConnector;
import java.util.concurrent.CompletableFuture;

/** A non-SSH terminal whose resource may need background cleanup after JediTerm stops. */
public interface ManagedTtyConnector extends TtyConnector {
    CompletableFuture<Void> closeFuture();

    default String encodingName() { return "UTF-8"; }
    default long disconnectedAtMillis() { return 0; }
}
