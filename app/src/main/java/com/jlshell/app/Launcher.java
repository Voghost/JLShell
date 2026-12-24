package com.jlshell.app;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Entry point that sets macOS system properties before AWT/Swing initialises.
 * macOS derives the application menu name from the main class's simple name,
 * so this class is deliberately named "Launcher" — but we override it with
 * {@code apple.awt.application.name} which takes precedence when set early enough.
 */
public class Launcher {
    private static final StartupSplash STARTUP_SPLASH = new StartupSplash();

    static StartupSplash startupSplash() { return STARTUP_SPLASH; }

    static void showStartupBeforeToolkit() {
        // 首个 trace 会初始化日志后端、打开文件。让它与 AWT 冷启动并行，
        // 连接库和插件仍等到启动页首帧提交后再加载，避免争用 EDT 所需的资源。
        var timing = CompletableFuture.supplyAsync(() -> {
            var trace = StartupTiming.trace();
            trace.mark("launcher-enter");
            return trace.step("splash-first-frame");
        }, Thread.ofPlatform().name("jlshell-startup-log")::start);
        if (javax.swing.SwingUtilities.isEventDispatchThread())
            throw new IllegalStateException("Startup must run on the launcher thread");
        STARTUP_SPLASH.show();
        try (var span = timing.join()) {
            try {
                STARTUP_SPLASH.firstFrame().get(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                span.failed(interrupted);
                Thread.currentThread().interrupt();
                STARTUP_SPLASH.hide();
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException
                     | java.util.concurrent.CancellationException failure) {
                span.failed(failure);
                // 视觉反馈失败不应阻止工作台启动。
                System.err.println("Unable to show startup window: " + failure);
                STARTUP_SPLASH.hide();
            }
        } catch (java.util.concurrent.CompletionException failure) {
            STARTUP_SPLASH.hide();
            throw failure;
        }
    }

    public static void main(String[] args) {
        // Must be set before any AWT/Swing class is loaded
        System.setProperty("apple.laf.useScreenMenuBar", "true");
        System.setProperty("apple.awt.application.appearance", "system");
        System.setProperty("apple.awt.application.name", "JLShell");
        System.setProperty("com.apple.mrj.application.apple.menu.about.name", "JLShell");

        showStartupBeforeToolkit();
        JlShellDesktopApplication.launch();
    }
}
