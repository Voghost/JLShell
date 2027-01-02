package com.jlshell.ui.swing;

import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.Locale;
import java.util.ResourceBundle;

import static org.junit.jupiter.api.Assertions.*;

class SidebarSortDialogTest {
    @Test void changingAFieldReleasesItsOldChoiceAndReorderingKeepsDirections() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var messages = ResourceBundle.getBundle("i18n/messages", Locale.ROOT);
            var initial = SidebarSort.parse("name");
            var editor = new SidebarSortDialog(initial, true, messages::getString);
            button(editor, "add").doClick(0);
            assertEquals("v1:name:asc,type:asc", editor.value().encode());
            assertFalse(button(editor, "up.0").isEnabled());
            assertFalse(button(editor, "down.1").isEnabled());
            var first = combo(editor, "field.0");
            assertEquals(5, first.getItemCount());
            first.setSelectedIndex(first.getItemCount() - 1);
            assertEquals("v1:modified:desc,type:asc", editor.value().encode());
            assertEquals(messages.getString("sidebar.sort.newest"), combo(editor, "direction.0").getSelectedItem());
            var second = combo(editor, "field.1");
            assertEquals(messages.getString("sidebar.sort.name"), second.getItemAt(2).toString());
            second.setSelectedIndex(2);
            combo(editor, "direction.0").setSelectedIndex(0);
            button(editor, "up.1").doClick(0);
            assertEquals("v1:name:asc,modified:asc", editor.value().encode());
            button(editor, "down.0").doClick(0);
            assertEquals("v1:modified:asc,name:asc", editor.value().encode());
            assertEquals("name", initial.encode());
        });
    }

    @Test void noRulesUsesManualOrderAndEachFieldCanBeAddedOnlyOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
            var messages = ResourceBundle.getBundle("i18n/messages", Locale.CHINA);
            var editor = new SidebarSortDialog(SidebarSort.parse("custom"), false, messages::getString);
            var add = button(editor, "add");
            int count = SidebarSort.Field.values().length;
            for (int i = 0; i < count; i++) add.doClick(0);
            assertFalse(add.isEnabled());
            assertEquals(count, editor.value().rules().size());
            for (int i = 0; i < count; i++) assertEquals(1, combo(editor, "field." + i).getItemCount());
            for (int i = 0; i < count; i++) button(editor, "remove.0").doClick(0);
            assertEquals("custom", editor.value().encode());
            assertTrue(add.isEnabled());
        });
    }

    private static JButton button(Container editor, String id) {
        return (JButton) find(editor, "sidebar.sort." + id);
    }

    private static JComboBox<?> combo(Container editor, String id) {
        return (JComboBox<?>) find(editor, "sidebar.sort." + id);
    }

    private static Component find(Container root, String name) {
        for (Component child : root.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container parent) {
                var match = find(parent, name);
                if (match != null) return match;
            }
        }
        return null;
    }
}
