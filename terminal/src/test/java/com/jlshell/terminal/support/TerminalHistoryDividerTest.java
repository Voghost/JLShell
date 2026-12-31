package com.jlshell.terminal.support;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.RequestOrigin;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.model.TerminalHistory;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import javax.swing.JScrollBar;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class TerminalHistoryDividerTest {
    @Test void resizesTheVisibleRuleWithoutWrappingOrChangingLiveOutput() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var settings = new JlshellSettingsProvider(new FontProfile("Monospaced", 14, false, 1.2),
                    TerminalColorScheme.dark());
            var style = new StyleState();
            style.setDefaultStyle(settings.defaultTextStyle());
            var buffer = new TerminalTextBuffer(120, 8, style);
            var panel = new Probe(settings, buffer, style);
            panel.init(new JScrollBar());
            var terminal = new LockedJediTerminal(panel, buffer, style);
            panel.setCoordAccessor(terminal);
            try {
                long at = LocalDateTime.of(2026, 12, 30, 9, 42, 18).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                var history = TerminalHistory.EMPTY.append("Local> dir\nDocuments     Downloads\nLocal>")
                        .disconnected(at).resumed(at + 753_000);
                terminal.writeCharacters("Local> ");
                int count = terminal.restoreScrollback(history);
                assertEquals(4, count);
                panel.getVerticalScrollModel().setMinimum(-count);
                for (var scheme : new TerminalColorScheme[]{TerminalColorScheme.dark(), TerminalColorScheme.light()}) {
                    settings.updateColorScheme(scheme);
                    for (int width : new int[]{920, 264, 108, 56, 600}) {
                        panel.setSize(width, 8 * panel.rowHeight());
                        int columns = Math.max(8, width / 9);
                        terminal.resize(new TermSize(columns, 8), RequestOrigin.User);
                        var bar = panel.getVerticalScrollModel();
                        bar.setValue(-count);
                        var image = paint(panel);
                        int y = 3 * panel.rowHeight() + panel.rowHeight() / 2;
                        int rule = image.getRGB(12, y);
                        int bg = image.getRGB(12, y - 1);
                        assertNotEquals(bg, rule, "left rule missing at width " + width);
                        assertEquals(rule, image.getRGB(width - 13, y), "right rule missing at width " + width);
                        if (width > 300) {
                            int ink = 0;
                            for (int x = width / 2 - 90; x < width / 2 + 90; x++) {
                                for (int dy = -5; dy <= 5; dy++) {
                                    if (dy != 0 && image.getRGB(x, y + dy) != bg) ink++;
                                }
                            }
                            assertTrue(ink > 40, "timestamp missing");
                        }
                        assertEquals(0, terminal.liveHistoryCount());
                        assertTrue(RestoredScrollback.isBoundary(buffer.getLine(-1)));
                        assertEquals("Local> ", buffer.getLine(0).getText());
                        assertFalse(buffer.getLine(-1).isWrapped());
                        // The directory listing may wrap. The separator always costs exactly one row.
                        assertEquals(2 + Math.ceilDiv("Local> dir".length(), columns)
                                + Math.ceilDiv("Documents     Downloads".length(), columns),
                                buffer.getHistoryLinesCount());
                        if (width == 920 || width == 264 || width == 108) {
                            String name = (scheme.isLight() ? "light" : "dark") + "-" + width;
                            try { ImageIO.write(image, "png", Path.of("target/history-" + name + ".png").toFile()); }
                            catch (IOException error) { throw new AssertionError(error); }
                        }
                    }
                }
            } finally {
                panel.dispose();
            }
        }).get(15, TimeUnit.SECONDS);
    }

    private static BufferedImage paint(Probe panel) {
        var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try { panel.paintComponent(g); } finally { g.dispose(); }
        return image;
    }

    private static final class Probe extends RefreshableTerminalPanel {
        Probe(JlshellSettingsProvider settings, TerminalTextBuffer buffer, StyleState style) {
            super(settings, buffer, style, settings, key -> key.endsWith(".offline") ? "离线于" : "时长");
        }
        int rowHeight() { return myCharSize.height; }
    }
}
