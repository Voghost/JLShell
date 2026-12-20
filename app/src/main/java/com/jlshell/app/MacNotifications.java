package com.jlshell.app;

import java.nio.file.Files;
import java.nio.file.Path;

/** A loose JAR has no macOS app identity. Keep those notifications in the workbench. */
final class MacNotifications {
    private MacNotifications() {}

    static Path library(Path executable) {
        Path macOS = executable.getParent();
        if (macOS == null || !macOS.endsWith("Contents/MacOS")) return null;
        // Finder may rename the outer .app, while its launcher keeps the packaged name.
        String launcher = executable.getFileName().toString();
        if (!launcher.equals("JLShell") && !launcher.equals("JLShellPreview")) return null;
        Path bundle = macOS.getParent().getParent();
        if (bundle == null || bundle.getFileName() == null || !bundle.getFileName().toString().endsWith(".app")) return null;
        return macOS.getParent().resolve("Frameworks/libjlshellnotifications.dylib");
    }

    private static boolean load() {
        try {
            Path path = ProcessHandle.current().info().command().map(Path::of)
                    .map(MacNotifications::library).orElse(null);
            if (path == null || !Files.isRegularFile(path)) return false;
            System.load(path.toString());
            return true;
        } catch (LinkageError | SecurityException unavailable) {
            return false;
        }
    }

    private static final boolean AVAILABLE = load();

    static void send(String summary) {
        if (AVAILABLE) post(summary);
    }

    private static native void post(String summary);
}
