package com.jlshell.ui.swing;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.awt.Desktop;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;

record SftpDownloadLocation(Path file, boolean completed) {
    static void installMenu(JComponent component, String label, Function<Point, SftpDownloadLocation> locationAt,
                            Consumer<Throwable> onError) {
        component.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { showMenu(event); }
            @Override public void mouseReleased(MouseEvent event) { showMenu(event); }

            private void showMenu(MouseEvent event) {
                if (!event.isPopupTrigger()) return;
                SftpDownloadLocation location = locationAt.apply(event.getPoint());
                if (location == null) return;
                var root = SwingUtilities.getRootPane(component);
                if (root == null) return;
                JPopupMenu menu = new JPopupMenu();
                JMenuItem open = new JMenuItem(label);
                open.addActionListener(ignored -> CompletableFuture.runAsync(location::open).exceptionally(error -> {
                    SwingUtilities.invokeLater(() -> onError.accept(error.getCause() == null ? error : error.getCause()));
                    return null;
                }));
                menu.add(open);
                // Keep the menu inside the enclosing popup so the click doesn't dismiss it as an outside click.
                Point point = SwingUtilities.convertPoint(component, event.getPoint(), root);
                var size = menu.getPreferredSize();
                menu.show(root, Math.max(0, Math.min(point.x, root.getWidth() - size.width)),
                        Math.max(0, Math.min(point.y, root.getHeight() - size.height)));
            }
        });
    }

    private void open() {
        Path absolute = file.toAbsolutePath();
        Path directory = absolute.getParent();
        try {
            if (directory == null || !Files.isDirectory(directory)) {
                throw new IOException(String.valueOf(directory));
            }
            if (Desktop.isDesktopSupported()) {
                Desktop desktop = Desktop.getDesktop();
                if (completed && Files.isRegularFile(absolute) && desktop.isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
                    try {
                        desktop.browseFileDirectory(absolute.toFile());
                        return;
                    } catch (UnsupportedOperationException | IllegalArgumentException ignored) {
                        // The file may have moved. Open its containing folder below.
                    }
                }
                if (desktop.isSupported(Desktop.Action.OPEN)) {
                    try {
                        desktop.open(directory.toFile());
                        return;
                    } catch (IOException | UnsupportedOperationException ignored) {
                        // Try the system launcher.
                    }
                }
            }
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String launcher = os.startsWith("windows") ? "explorer.exe" : os.startsWith("mac") ? "/usr/bin/open" : "xdg-open";
            new ProcessBuilder(launcher, directory.toString()).start();
        } catch (IOException error) {
            throw new CompletionException(error);
        }
    }
}
