package com.jlshell.ui.swing;

import com.jlshell.terminal.model.TerminalHistory;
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
            assertEquals(TerminalHistory.EMPTY, view.historySnapshot());
            view.restoreHistory(TerminalHistory.EMPTY.append("before").disconnected(1000));
            var first = handle("recent");
            view.attach(first);
            var prior = (TerminalHistory) first.component().getClientProperty("scrollback");
            assertEquals("before", prior.sessions().getFirst().text());
            assertTrue(prior.sessions().getFirst().resumedAt() > 1000);
            var snapshot = view.historySnapshot();
            assertEquals(prior.append("recent"), snapshot);
            assertSame(snapshot, view.historySnapshot());
            long start = System.currentTimeMillis();
            view.disconnected("Disconnected", () -> {});
            var offline = view.historySnapshot();
            long ended = offline.sessions().getLast().disconnectedAt();
            assertTrue(ended >= start && ended <= System.currentTimeMillis());
            view.disconnected("Failed", () -> {});
            assertSame(offline, view.historySnapshot());
            var output = find(view, "terminal.history.text", JTextArea.class);
            assertNotNull(output);
            assertFalse(output.isEditable());
            assertEquals("before\n\nrecent\n", output.getText());
            assertNotNull(find(view, "terminal.reconnect", JButton.class));
            var current = handle("current");
            view.attach(current);
            assertNull(find(view, "terminal.history.toggle", JToggleButton.class));
            assertNull(find(view, "terminal.history.text", JTextArea.class));
            assertTrue(SwingUtilities.isDescendingFrom(current.component(), view));
            var resumed = (TerminalHistory) current.component().getClientProperty("scrollback");
            assertEquals(ended, resumed.sessions().getLast().disconnectedAt());
            assertTrue(resumed.sessions().getLast().resumedAt() >= ended);
            assertEquals(resumed.append("current"), view.historySnapshot());
            view.close();
            assertEquals(TerminalHistory.EMPTY, view.historySnapshot());
        });
    }

    @Test
    void limitsRestoredHistoryAndHandlesAnEmptySession() {
        var previous = TerminalHistory.EMPTY.append("previous").disconnected(1000).resumed(2000);
        assertSame(previous, previous.append("").disconnected(3000));
        assertEquals("current", TerminalHistory.EMPTY.append("current").sessions().getFirst().text());
        String tail = "x".repeat(65535);
        assertEquals(TerminalHistory.EMPTY.append(tail), previous.append("old😀" + tail));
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
