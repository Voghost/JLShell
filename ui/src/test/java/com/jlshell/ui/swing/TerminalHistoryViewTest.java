package com.jlshell.ui.swing;

import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.ui.model.WorkspaceTabs;
import com.jlshell.ui.service.I18nService;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Proxy;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class TerminalHistoryViewTest {
    @Test
    void survivesDisconnectAndFailedRetryWithoutReplayingAnything() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var view = new SwingSessionView(new WorkspaceTabs(), null, "Monitor", null, "Settings",
                    new I18nService(Locale.ENGLISH));
            assertEquals("", view.historySnapshot());
            view.restoreHistory("before");
            var first = handle("recent");
            view.attach(first);
            assertEquals("before", first.component().getClientProperty("scrollback"));
            String snapshot = view.historySnapshot();
            assertTrue(snapshot.startsWith("before\n"));
            assertTrue(snapshot.endsWith("\nrecent"));
            assertSame(snapshot, view.historySnapshot());
            view.disconnected("Disconnected", () -> {});
            view.disconnected("Failed", () -> {});
            var output = find(view, "terminal.history.text", JTextArea.class);
            assertNotNull(output);
            assertFalse(output.isEditable());
            assertEquals(snapshot, output.getText());
            assertNotNull(find(view, "terminal.reconnect", JButton.class));
            var current = handle("current");
            view.attach(current);
            assertNull(find(view, "terminal.history.toggle", JToggleButton.class));
            assertNull(find(view, "terminal.history.text", JTextArea.class));
            assertTrue(SwingUtilities.isDescendingFrom(current.component(), view));
            assertEquals(snapshot, current.component().getClientProperty("scrollback"));
            assertEquals(TerminalHistoryView.combine(snapshot, "current"), view.historySnapshot());
            view.close();
            assertEquals("", view.historySnapshot());
        });
    }

    @Test
    void limitsRestoredHistoryAndHandlesAnEmptySession() {
        assertEquals("", TerminalHistoryView.snapshot(null));
        assertEquals("previous", TerminalHistoryView.combine("previous", ""));
        assertEquals("current", TerminalHistoryView.combine(null, "current"));
        String tail = "x".repeat(65535);
        assertEquals(tail, TerminalHistoryView.combine("previous", "old😀" + tail));
    }

    private static TerminalViewHandle handle(String text) {
        var component = new JPanel();
        return (TerminalViewHandle) Proxy.newProxyInstance(TerminalViewHandle.class.getClassLoader(),
                new Class<?>[]{TerminalViewHandle.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "component" -> component;
                    case "historySnapshot" -> text;
                    case "restoreScrollback" -> {
                        component.putClientProperty("scrollback", args[0]);
                        yield null;
                    }
                    case "sendStringToTerminal", "sendStringToTerminalSilently" -> throw new AssertionError("Replay");
                    default -> null;
                });
    }

    private static <T extends Component> T find(Container parent, String name, Class<T> type) {
        for (Component child : parent.getComponents()) {
            if (name.equals(child.getName())) return type.cast(child);
            if (child instanceof Container container) {
                T match = find(container, name, type);
                if (match != null) return match;
            }
        }
        return null;
    }
}
