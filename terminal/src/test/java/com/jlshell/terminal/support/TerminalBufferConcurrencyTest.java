package com.jlshell.terminal.support;

import com.jediterm.terminal.model.JediTerminal;
import com.jediterm.terminal.model.LinesStorage;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalBufferConcurrencyTest {
    @Test void cursorOperationsAndMouseReadsHoldTheOutputBufferLock() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var settings = settings();
            var widget = JlshellJediTermWidget.create(60, 12, settings, key -> key);
            var panel = (RefreshableTerminalPanel) widget.getTerminalPanel();
            var buffer = widget.getTerminalTextBuffer();
            var terminal = (JediTerminal) widget.getTerminal();
            panel.setSize(panel.getPreferredSize());
            try {
                guardStorage(buffer, "screenLinesStorage");
                guardStorage(buffer, "historyLinesStorage");
                terminal.horizontalTab();
                terminal.backspace();
                terminal.cursorForward(1);
                terminal.cursorBackward(1);
                terminal.linePositionAbsolute(3);
                terminal.setX(0);
                terminal.setY(5);
                terminal.saveCursor();
                terminal.restoreCursor();
                terminal.writeUnwrappedString("row ".repeat(30));
                // Hovering an empty row calls getStyleAt -> getLine, which appends that row.
                panel.processMouseMotionEvent(mouse(panel, MouseEvent.MOUSE_MOVED, 1));
                panel.processMouseEvent(mouse(panel, MouseEvent.MOUSE_CLICKED, 2));
                // URL detection and Copy read selection rows; Paste requires a real clipboard.
                panel.getActions().get(0).isEnabled(null);
                panel.getActions().get(1).isEnabled(null);
                panel.clearBuffer(true);
                terminal.reset(true);
                paint(panel);
            } finally { widget.close(); }
        }).get(15, TimeUnit.SECONDS);
    }

    @Test void outputWithTabsAndCursorMovesCanRunAlongsideHoverAndPainting() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var settings = settings();
            var style = new StyleState();
            style.setDefaultStyle(settings.defaultTextStyle());
            var buffer = new TerminalTextBuffer(60, 12, style, 100);
            var panel = new RefreshableTerminalPanel(settings, buffer, style, settings, key -> key);
            panel.init(new javax.swing.JScrollBar());
            panel.setSize(panel.getPreferredSize());
            var terminal = new LockedJediTerminal(panel, buffer, style);
            panel.setCoordAccessor(terminal);
            var output = new CompletableFuture<Void>();
            Thread writer = Thread.ofPlatform().daemon().name("test-terminal-output").unstarted(() -> {
                try {
                    for (int i = 0; i < 3000 && !Thread.currentThread().isInterrupted(); i++) {
                        terminal.writeCharacters("row=" + i);
                        terminal.horizontalTab();
                        terminal.writeCharacters(" INFO connected");
                        terminal.cursorBackward(1);
                        terminal.cursorForward(1);
                        terminal.carriageReturn();
                        terminal.newLine();
                    }
                    terminal.writeCharacters("output-complete");
                    output.complete(null);
                } catch (Throwable failure) { output.completeExceptionally(failure); }
            });
            writer.start();
            try {
                for (int i = 0; i < 200; i++) {
                    panel.processMouseMotionEvent(mouse(panel, MouseEvent.MOUSE_MOVED, 1));
                    paint(panel);
                }
                try { output.get(15, TimeUnit.SECONDS); }
                catch (Exception failure) { throw new AssertionError(failure); }
                paint(panel);
                buffer.lock();
                try {
                    assertEquals(100, buffer.getHistoryLinesCount());
                    assertTrue(buffer.getScreenLines().contains("output-complete"));
                    for (int row = -buffer.getHistoryLinesCount(); row < buffer.getHeight(); row++) {
                        assertNotNull(buffer.getLine(row));
                    }
                } finally { buffer.unlock(); }
            } finally {
                writer.interrupt();
                try { writer.join(2000); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                panel.dispose();
            }
        }).get(30, TimeUnit.SECONDS);
    }

    private static JlshellSettingsProvider settings() {
        return new JlshellSettingsProvider(new FontProfile("Monospaced", 13, false, 1), TerminalColorScheme.dark());
    }

    private static MouseEvent mouse(RefreshableTerminalPanel panel, int kind, int count) {
        return new MouseEvent(panel, kind, System.currentTimeMillis(), 0, 15,
                panel.getHeight() - 30, count, false,
                kind == MouseEvent.MOUSE_MOVED ? MouseEvent.NOBUTTON : MouseEvent.BUTTON1);
    }

    private static void paint(RefreshableTerminalPanel panel) {
        var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { panel.paintComponent(graphics); }
        finally { graphics.dispose(); }
    }

    private static void guardStorage(TerminalTextBuffer buffer, String name) {
        try {
            var lockField = TerminalTextBuffer.class.getDeclaredField("myLock");
            lockField.setAccessible(true);
            var lock = (ReentrantLock) lockField.get(buffer);
            var field = TerminalTextBuffer.class.getDeclaredField(name);
            field.setAccessible(true);
            var storage = (LinesStorage) field.get(buffer);
            field.set(buffer, Proxy.newProxyInstance(LinesStorage.class.getClassLoader(),
                    new Class<?>[]{LinesStorage.class}, (proxy, method, arguments) -> {
                        if (method.getName().equals("get") || method.getName().equals("clear")) {
                            assertTrue(lock.isHeldByCurrentThread(), "Unprotected " + name + "." + method.getName());
                        }
                        try { return method.invoke(storage, arguments); }
                        catch (InvocationTargetException error) { throw error.getCause(); }
                    }));
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
}
