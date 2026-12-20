package com.jlshell.app;

import com.jlshell.core.support.RecentApplicationLogs;
import com.jlshell.core.support.RecentApplicationLogs.Entry;

import java.awt.TrayIcon;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Delivers fixed, localised summaries. Neither shell commands nor notification bodies take user input. */
final class DesktopNotifications implements AutoCloseable {
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12), Thread.ofPlatform().daemon().name("desktop-notifications").factory(),
            new ThreadPoolExecutor.DiscardOldestPolicy());
    private final AutoCloseable subscription;

    DesktopNotifications(RecentApplicationLogs logs, BooleanSupplier enabled, Function<String, String> text, TrayIcon tray) {
        worker.allowCoreThreadTimeOut(true);
        subscription = logs.onImportant(event -> {
            if (!enabled.getAsBoolean()) return;
            String key = summaryKey(event);
            if (key == null) return;
            boolean problem = event.problem();
            worker.execute(() -> {
                if (!enabled.getAsBoolean()) return;
                // While older notifications are being delivered the user may already have answered.
                if (event.approvalPending() && logs.snapshot().stream().noneMatch(e -> e.id() == event.id())) return;
                String summary = text.apply(key);
                List<String> command = command(System.getProperty("os.name", ""), summary);
                if (!command.isEmpty() && run(command)) return;
                if (tray != null && !worker.isShutdown()) {
                    tray.displayMessage("JLShell", summary, problem ? TrayIcon.MessageType.WARNING : TrayIcon.MessageType.INFO);
                }
            });
        });
    }

    static String summaryKey(Entry entry) {
        if (!entry.important()) return null;
        return switch (entry.category()) {
            case AI -> entry.approvalPending() ? "notifications.ai.approval"
                    : entry.problem() ? "notifications.ai.failed" : "notifications.ai.done";
            case TRANSFER -> entry.problem() ? "notifications.transfer.failed" : "notifications.transfer.done";
            case CONNECTION -> entry.problem() ? "notifications.connection.failed" : null;
            case PLUGIN -> "notifications.plugin.attention";
            case OTHER -> null; // Foreground errors already have their own dialog.
        };
    }

    // On Windows the application's registered AWT tray icon uses the shell notification area.
    static List<String> command(String os, String summary) {
        String name = os.toLowerCase(Locale.ROOT);
        if (name.startsWith("mac") || name.contains("darwin")) {
            return List.of("/usr/bin/osascript", "-e",
                    "on run argv\n display notification (item 1 of argv) with title \"JLShell\"\nend run", summary);
        }
        if (name.contains("linux")) return List.of("notify-send", "--app-name=JLShell", "--", "JLShell", summary);
        return List.of();
    }

    private static boolean run(List<String> command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            return process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException | SecurityException unavailable) {
            return false;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    @Override public void close() {
        try { subscription.close(); } catch (Exception ignored) { /* Shutdown continues. */ }
        worker.shutdownNow();
    }
}
