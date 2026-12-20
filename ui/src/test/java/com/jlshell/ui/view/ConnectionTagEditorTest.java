package com.jlshell.ui.view;

import com.jlshell.ui.service.I18nService;
import java.awt.Container;
import java.awt.event.InputMethodEvent;
import java.text.AttributedString;
import java.util.List;
import java.util.Locale;
import javax.swing.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConnectionTagEditorTest {
    @Test void commitsOneTagAtATimeAndLeavesInputMethodCompositionAlone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var editor = new ConnectionTagEditor(new I18nService(Locale.getDefault()), List.of("DB"));
            var input = child(editor, JTextField.class);
            var chips = (JPanel) child(editor, JScrollPane.class).getViewport().getView();
            input.setText("pin");
            composition(input, "pin", 0);
            input.postActionEvent();
            assertEquals("pin", input.getText());
            assertEquals(List.of("DB"), editor.tags());
            composition(input, "拼", 1);
            input.setText(" 拼，音 ");
            input.postActionEvent();
            assertEquals("", input.getText());
            input.setText("db");
            input.postActionEvent();
            input.postActionEvent();
            assertEquals(List.of("DB", "拼，音"), editor.tags());
            assertEquals(2, chips.getComponentCount());
            ((JButton) chips.getComponent(0)).doClick(0);
            input.setText("unconfirmed");
            assertEquals(List.of("拼，音", "unconfirmed"), editor.tags());
            assertEquals(1, chips.getComponentCount());
        });
    }

    @Test void wrapsChipsAndKeepsTheRemoveIconAccessibleForLongNames() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String longName = "数据库".repeat(100);
            var tags = List.of(longName, "Development", "Production", "Staging");
            var editor = new ConnectionTagEditor(new I18nService(Locale.getDefault()), tags);
            var scroll = child(editor, JScrollPane.class);
            var chips = (JPanel) scroll.getViewport().getView();
            chips.setSize(160, 200);
            chips.doLayout();
            var chip = (JButton) chips.getComponent(0);
            assertTrue(chip.getX() + chip.getWidth() <= chips.getWidth());
            assertTrue(chip.getToolTipText().contains(longName));
            assertTrue(chips.getComponent(1).getY() >= chip.getY() + chip.getHeight());
            assertTrue(chips.getPreferredSize().height > scroll.getPreferredSize().height);
            assertEquals(tags, editor.tags());
        });
    }

    private static <T> T child(Container root, Class<T> type) {
        for (var component : root.getComponents()) {
            if (type.isInstance(component)) return type.cast(component);
            if (component instanceof Container container) {
                T nested = child(container, type);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static void composition(JTextField input, String text, int committed) {
        var event = new InputMethodEvent(input, InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                new AttributedString(text).getIterator(), committed, null, null);
        for (var listener : input.getInputMethodListeners()) listener.inputMethodTextChanged(event);
    }
}
