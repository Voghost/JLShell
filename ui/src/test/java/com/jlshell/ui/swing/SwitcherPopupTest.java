package com.jlshell.ui.swing;

import com.jlshell.ui.swing.idea.IdeaListPopup;
import com.jlshell.ui.swing.idea.IdeaListPopup.Row;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SwitcherPopupTest {
    @Test void filterKeepsGroupsFooterAndKeyboardSelectionIndependentOfEmptyResults() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : AppTheme.values()) {
                SwingTheme.install(theme, "#8b5cf6", null, 13);
                var opened = new AtomicInteger();
                var managed = new AtomicInteger();
                var popup = new IdeaListPopup(List.of(
                        Row.action("Default", null, "✓", "Current", opened::incrementAndGet),
                        Row.action("Dev", null, "", "Projects", opened::incrementAndGet),
                        new Row("Long".repeat(90), "Host <Alpha> & beta", null, "", null, true, List.of(),
                                opened::incrementAndGet)), "Search", "No results",
                        Row.action("Manage", null, "", null, managed::incrementAndGet));
                var search = (JTextField) named(popup, "popup.search");
                var list = (JList<?>) named(popup, "popup.list");
                var count = (JLabel) named(popup, "popup.count");
                var empty = named(popup, "popup.empty");
                var size = popup.getPreferredSize();
                assertTrue(size.width < 450);
                assertEquals(JViewport.SIMPLE_SCROLL_MODE, ((JViewport) list.getParent()).getScrollMode());
                assertEquals(3, list.getModel().getSize());
                assertEquals("3", count.getText());
                assertEquals(0, list.getSelectedIndex());
                press(search, "UP");
                assertEquals(2, list.getSelectedIndex());
                press(search, "DOWN");
                assertEquals(0, list.getSelectedIndex());
                search.setText(" alpha ");
                assertEquals("1 / 3", count.getText());
                assertEquals("Projects", ((Row) list.getSelectedValue()).group());
                assertEquals(size, popup.getPreferredSize());
                list.setSize(size);
                var cell = list.getCellBounds(0, 0);
                assertTrue(list.getToolTipText(mouse(list, MouseEvent.MOUSE_MOVED, cell.height - 5))
                        .contains("&lt;Alpha&gt; &amp; beta"));
                list.dispatchEvent(mouse(list, MouseEvent.MOUSE_RELEASED, 2));
                assertEquals(0, opened.get(), "Clicking a group caption must not open its first project");
                search.setText("no-match");
                assertTrue(empty.isVisible());
                assertTrue(list.isSelectionEmpty());
                press(search, "ENTER");
                assertEquals(0, opened.get());
                assertTrue(popup.isVisible());
                search.setText("");
                assertFalse(empty.isVisible());
                assertEquals(0, list.getSelectedIndex());
                ((JButton) named(popup, "popup.manage")).doClick(0);
                assertEquals(1, managed.get());
                assertFalse(popup.isVisible());
            }
        });
    }

    @Test void duplicateNamesKeepTheirHostOrOrdinalAndActivateOnlyTheRequestedSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var selected = new AtomicInteger();
            var rows = SwingWorkbench.numberDuplicateSessions(List.of(
                    new Row("test", "Local Shell", null, "", null, true, List.of(), () -> selected.set(1)),
                    new Row("test", "Local Shell", null, "✓", null, true, List.of(), () -> selected.set(2)),
                    new Row("test", "user@192.0.2.1:22", null, "", null, true, List.of(), () -> selected.set(3))));
            assertNotEquals(rows.get(0).title(), rows.get(1).title());
            assertEquals("test", rows.get(2).title());
            var popup = new IdeaListPopup(rows, "Sessions", "No results", null);
            var search = (JTextField) named(popup, "popup.search");
            var list = (JList<?>) named(popup, "popup.list");
            assertEquals(1, list.getSelectedIndex());
            search.setText("192.0.2");
            assertEquals(1, list.getModel().getSize());
            search.setText("");
            assertEquals(1, list.getSelectedIndex());
            search.setText("#1");
            press(search, "ENTER");
            assertEquals(1, selected.get());
            assertFalse(popup.isVisible());
        });
    }

    private static MouseEvent mouse(JList<?> list, int type, int y) {
        return new MouseEvent(list, type, 0L, 0, 10, y, 1, false, MouseEvent.BUTTON1);
    }

    private static void press(JComponent target, String key) {
        Object mapping = target.getInputMap().get(KeyStroke.getKeyStroke(key));
        target.getActionMap().get(mapping).actionPerformed(null);
    }

    private static Component named(Container parent, String name) {
        for (Component child : parent.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container container) {
                Component match = named(container, name);
                if (match != null) return match;
            }
        }
        return null;
    }
}
