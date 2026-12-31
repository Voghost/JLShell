package com.jlshell.terminal.support;

import com.jediterm.core.compatibility.Point;
import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.RequestOrigin;
import com.jediterm.terminal.model.CharBuffer;
import com.jediterm.terminal.model.SelectionUtil;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalSelection;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.util.CharUtils;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.model.TerminalHistory;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class RestoredScrollbackTest {
    @Test void restoresOnlyToNegativeRowsAndKeepsLiveHistorySeparate() {
        var buffer = new TerminalTextBuffer(40, 6, new StyleState(), 8);
        var history = new TerminalOutputHistory(buffer);
        buffer.writeString(0, 1, new CharBuffer("login"));
        buffer.moveScreenLinesToHistory();
        buffer.writeString(0, 1, new CharBuffer("shell $"));
        var restored = new RestoredScrollback(TerminalHistory.EMPTY.append("older\n\npassword=hidden\nprevious\033"), false);
        restored.prepend(buffer);
        assertEquals(6, buffer.getHistoryLinesCount());
        assertEquals("older", buffer.getLine(-6).getText());
        assertEquals("", buffer.getLine(-5).getText());
        assertEquals("•••", buffer.getLine(-4).getText());
        assertEquals("previous", buffer.getLine(-3).getText());
        assertTrue(RestoredScrollback.isBoundary(buffer.getLine(-2)));
        assertEquals("login", buffer.getLine(-1).getText());
        assertEquals("shell $", buffer.getLine(0).getText());
        assertEquals("login\nshell $", history.snapshot());
        assertEquals(1, restored.liveCount(buffer.getHistoryLinesStorage()));
    }

    @Test void wrapsFromTheLeftWithoutSplittingWideCharactersOrSurrogatePairs() {
        var buffer = new TerminalTextBuffer(6, 4, new StyleState(), 20);
        new RestoredScrollback(TerminalHistory.EMPTY.append("12345中ab\n12345😀xy"), false).prepend(buffer);
        assertEquals(5, buffer.getHistoryLinesCount());
        assertEquals("12345", buffer.getLine(-5).getText());
        assertTrue(buffer.getLine(-5).isWrapped());
        assertEquals("中" + CharUtils.DWC + "ab", buffer.getLine(-4).getText());
        assertFalse(buffer.getLine(-4).isWrapped());
        assertEquals("12345", buffer.getLine(-3).getText());
        assertEquals("😀xy", buffer.getLine(-2).getText());
        assertTrue(RestoredScrollback.isBoundary(buffer.getLine(-1)));
    }

    @Test void prioritizesRecentRowsAndNeverResurrectsClearedHistory() {
        var buffer = new TerminalTextBuffer(40, 6, new StyleState(), 3);
        buffer.writeString(0, 1, new CharBuffer("login"));
        buffer.moveScreenLinesToHistory();
        var restored = new RestoredScrollback(TerminalHistory.EMPTY.append("old\nolder\nlatest"), false);
        restored.prepend(buffer);
        assertEquals("latest", buffer.getLine(-3).getText());
        assertTrue(RestoredScrollback.isBoundary(buffer.getLine(-2)));
        assertEquals("login", buffer.getLine(-1).getText());
        buffer.clearHistory();
        assertFalse(restored.detach());
    }

    @Test void aMatchingRulePrintedByTheShellIsStillLiveOutput() {
        var buffer = new TerminalTextBuffer(40, 6, new StyleState(), 20);
        var history = new TerminalOutputHistory(buffer);
        String rule = "────────────────────────";
        new RestoredScrollback(TerminalHistory.EMPTY.append("first\n" + rule + "\nsecond"), false).prepend(buffer);
        assertFalse(RestoredScrollback.isBoundary(buffer.getLine(-3)));
        buffer.writeString(0, 1, new CharBuffer("live"));
        buffer.writeString(0, 2, new CharBuffer(rule));
        buffer.moveScreenLinesToHistory();
        assertEquals("live\n" + rule, history.snapshot());
    }

    @Test void aLargeTranscriptCanRewrapWithoutChangingItsContents() {
        String old = "中文abc😀".repeat(8000);
        var restored = new RestoredScrollback(TerminalHistory.EMPTY.append(old), false);
        for (int width : new int[]{80, 27, 132}) {
            var buffer = new TerminalTextBuffer(width, 10, new StyleState(), 5000);
            restored.prepend(buffer);
            var result = new StringBuilder();
            for (int row = -buffer.getHistoryLinesCount(); row < -1; row++) {
                var line = buffer.getLine(row);
                assertTrue(line.length() <= width);
                assertEquals(row < -2, line.isWrapped());
                result.append(line.getText());
            }
            assertEquals(old, result.toString().replace(String.valueOf(CharUtils.DWC), ""));
            assertTrue(restored.detach());
            assertEquals(0, buffer.getHistoryLinesCount());
        }
    }

    @Test void resizingAndFullScreenAppsNeverPullOldRowsIntoTheShellOrPlugin() throws Exception {
        var widget = SwingExecutors.supplyOnEdtAsync(() -> JlshellJediTermWidget.create(80, 12,
                new JlshellSettingsProvider(new FontProfile("Monospaced", 14, false, 1),
                        TerminalColorScheme.dark()), key -> key)).get();
        var access = new VisibleTerminalAccess("test", widget, () -> "/tmp");
        try {
            SwingUtilities.invokeAndWait(() -> {
                var terminal = widget.getTerminal();
                var buffer = widget.getTerminalTextBuffer();
                var panel = widget.getTerminalPanel();
                terminal.writeCharacters("shell $");
                var cursor = terminal.getCursorPosition();
                widget.restoreScrollback(TerminalHistory.EMPTY.append("previous"));
                widget.restoreScrollback(TerminalHistory.EMPTY.append("previous"));
                assertEquals(2, buffer.getHistoryLinesCount());
                assertEquals(cursor, terminal.getCursorPosition());
                assertEquals(0, panel.getVerticalScrollModel().getValue());
                assertEquals(-2, panel.getVerticalScrollModel().getMinimum());
                panel.getVerticalScrollModel().setValue(-2);
                assertEquals("previous", buffer.getLine(panel.getVerticalScrollModel().getValue()).getText());
                panel.getVerticalScrollModel().setValue(0);
                terminal.resize(new TermSize(50, 18), RequestOrigin.User);
                assertEquals("shell $", buffer.getLine(0).getText());
                assertEquals("previous", buffer.getLine(-2).getText());
                terminal.useAlternateBuffer(true);
                assertEquals(0, buffer.getHistoryLinesCount());
                terminal.resize(new TermSize(100, 22), RequestOrigin.User);
                terminal.useAlternateBuffer(false);
                assertEquals("shell $", buffer.getLine(0).getText());
                assertEquals("previous", buffer.getLine(-2).getText());
                assertEquals(2, buffer.getHistoryLinesCount());
                assertEquals(0, widget.liveHistoryCount());
                var selection = new TerminalSelection(new Point(0, -2), new Point(5, 0));
                assertTrue(SelectionUtil.getSelectionText(selection, buffer).contains("previous"));
                try {
                    var field = com.jediterm.terminal.ui.TerminalPanel.class.getDeclaredField("mySelection");
                    field.setAccessible(true);
                    field.set(panel, selection);
                } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
                assertEquals("", widget.liveSelection());
            });
            var result = access.snapshot(500, 10000).get(2, TimeUnit.SECONDS);
            assertEquals("", result.history());
            assertEquals("", result.selection());
            assertFalse(result.screen().contains("previous"));
            assertTrue(result.screen().contains("shell $"));
            assertTrue(access.events(0, 10).events().isEmpty());
        } finally {
            access.close();
            SwingUtilities.invokeAndWait(widget::close);
        }
    }
}
