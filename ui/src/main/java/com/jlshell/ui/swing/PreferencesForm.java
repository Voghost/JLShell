package com.jlshell.ui.swing;

import javax.swing.JComponent;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Optional Swing client properties for independently versioned preferences pages. EDT only. */
final class PreferencesForm {
    private static final String APPLY = "jlshell.preferences.apply";
    private static final String DIRTY = "jlshell.preferences.dirty";
    private static final String BUSY = "jlshell.preferences.busy";

    private PreferencesForm() {}

    static void bind(JComponent page, Runnable changed) {
        if (!(page.getClientProperty(APPLY) instanceof Supplier<?>)) return;
        SettingsStyle.controls(page);
        page.addPropertyChangeListener(DIRTY, e -> changed.run());
        page.addPropertyChangeListener(BUSY, e -> changed.run());
        page.putClientProperty("jlshell.preferences.integrated", true);
    }

    static boolean dirty(JComponent page) {
        return page != null && Boolean.TRUE.equals(page.getClientProperty(DIRTY))
                && page.getClientProperty(APPLY) instanceof Supplier<?>;
    }

    static boolean busy(JComponent page) {
        return Boolean.TRUE.equals(page.getClientProperty(BUSY))
                && page.getClientProperty(APPLY) instanceof Supplier<?>;
    }

    static CompletableFuture<Boolean> apply(JComponent page) {
        Object result = ((Supplier<?>) page.getClientProperty(APPLY)).get();
        if (result instanceof CompletableFuture<?> future) return future.thenApply(Boolean.TRUE::equals);
        return CompletableFuture.failedFuture(new IllegalStateException("Invalid preferences apply callback"));
    }
}
