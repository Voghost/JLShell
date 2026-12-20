package com.jlshell.ui.swing;

import com.jlshell.sftp.model.RemoteFileType;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SftpFileIconTest {
    @Test void fileTypeWinsOverSuffixAndSpecialNamesWinOverLastExtension() {
        assertEquals(SftpFileIcon.FOLDER, SftpFileIcon.of("archive.tar.gz", RemoteFileType.DIRECTORY));
        assertEquals(SftpFileIcon.LINK, SftpFileIcon.of("main.rs", RemoteFileType.SYMLINK));
        assertEquals(SftpFileIcon.DOCKER, file("Dockerfile.dev"));
        assertEquals(SftpFileIcon.DOCKER, file("docker-compose.yml"));
        assertEquals(SftpFileIcon.GO, file("go.mod"));
        assertEquals(SftpFileIcon.SETTINGS, file(".env.local"));
        assertEquals(SftpFileIcon.SHELL, file(".zshrc"));
        assertEquals(SftpFileIcon.VIM, file(".viminfo"));
        assertEquals(SftpFileIcon.LOG, file("app.log.2"));
        assertEquals(SftpFileIcon.LOG, file("gateway.LOG-2026-12-01"));
        assertEquals(SftpFileIcon.LOG, file("access_log"));
        assertEquals(SftpFileIcon.LOG, file("worker.log.txt"));
        assertEquals(SftpFileIcon.ARCHIVE, file("app.log.2.gz"));
        assertEquals(SftpFileIcon.TYPESCRIPT, file("declaration.d.ts"));
        assertEquals(SftpFileIcon.REACT, file("Editor.TSX"));
        assertEquals(SftpFileIcon.PYTHON, file("脚本.PY"));
        assertEquals(SftpFileIcon.IMAGE, file("photo.HEIC"));
        assertEquals(SftpFileIcon.VIDEO, file("recording.webm"));
        assertEquals(SftpFileIcon.AUDIO, file("music.flac"));
        assertEquals(SftpFileIcon.FILE, file("file-without-extension"));
        assertEquals(SftpFileIcon.FILE, file("file.unknown"));
    }

    @Test void allFileTypesUseOneThemeColorIncludingWhenDisabled() throws Exception {
        ConnectionSystem.prepareIcons();
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : List.of(AppTheme.DARK, AppTheme.LIGHT)) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                var label = new JLabel();
                for (boolean enabled : new boolean[]{true, false}) {
                    label.setEnabled(enabled);
                    int expected = UIManager.getColor(enabled ? "JLShell.icon" : "Label.disabledForeground").getRGB();
                    for (var icon : SftpFileIcon.values()) {
                        var image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
                        var g = image.createGraphics();
                        try {
                            g.scale(4, 4);
                            icon.paintIcon(label, g, 0, 0);
                        } finally { g.dispose(); }
                        // Ignore antialiased edge pixels where alpha compositing rounds the color.
                        int[] colors = Arrays.stream(image.getRGB(0, 0, 64, 64, null, 0, 64))
                                .filter(pixel -> (pixel >>> 24) == 255).distinct().toArray();
                        assertArrayEquals(new int[]{expected}, colors, theme + " " + icon);
                    }
                }
            }
        });
    }

    @Test void bundledIconsAreDistinctAndAdaptToBothThemes() throws Exception {
        ConnectionSystem.prepareIcons();
        SwingUtilities.invokeAndWait(() -> {
            var icons = List.of(SftpFileIcon.FOLDER, file("a.png"), file("a.mp4"), file("a.ts"), file("a.py"));
            var dark = new int[icons.size()];
            for (var theme : List.of(AppTheme.DARK, AppTheme.LIGHT)) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                var shapes = new java.util.HashSet<Integer>();
                for (int i = 0; i < icons.size(); i++) {
                    var icon = icons.get(i);
                    var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
                    var g = image.createGraphics();
                    try {
                        g.scale(2, 2);
                        icon.paintIcon(new JLabel(), g, 0, 0);
                    } finally { g.dispose(); }
                    int[] pixels = image.getRGB(0, 0, 32, 32, null, 0, 32);
                    if (theme == AppTheme.DARK) dark[i] = Arrays.hashCode(pixels);
                    else assertNotEquals(dark[i], Arrays.hashCode(pixels), icon.name());
                    Arrays.setAll(pixels, index -> pixels[index] >>> 24);
                    assertTrue(Arrays.stream(pixels).sum() > 10000, icon.name());
                    assertTrue(shapes.add(Arrays.hashCode(pixels)), icon.name());
                }
            }
        });
    }

    private static SftpFileIcon file(String name) {
        return SftpFileIcon.of(name, RemoteFileType.FILE);
    }
}
