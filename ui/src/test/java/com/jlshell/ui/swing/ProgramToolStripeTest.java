package com.jlshell.ui.swing;

import java.util.List;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProgramToolStripeTest {
    @Test
    void overflowReflectsHiddenSelectionAndDisappearsOnResizeOrRemoval() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var stripe = new ProgramToolStripe();
            var database = ProgramToolStripe.shortcut(new WorkbenchIcon(WorkbenchIcon.Kind.DATABASE));
            var chat = ProgramToolStripe.shortcut(new WorkbenchIcon(WorkbenchIcon.Kind.CHAT));
            var other = ProgramToolStripe.shortcut(new WorkbenchIcon(WorkbenchIcon.Kind.PLUGIN));
            other.setSelected(true);
            stripe.setShortcuts(List.of(database, chat, other), "Tools");
            stripe.setSize(30, 64);
            stripe.doLayout();
            var more = (JButton) stripe.getComponent(3);
            assertTrue(database.isVisible());
            assertFalse(chat.isVisible());
            assertFalse(other.isVisible());
            assertTrue(more.isVisible());
            assertTrue(more.isSelected());
            assertEquals(34, more.getY());
            stripe.setSize(30, 98);
            stripe.doLayout();
            assertTrue(chat.isVisible());
            assertTrue(other.isVisible());
            assertFalse(more.isVisible());
            assertEquals(68, other.getY());
            stripe.setShortcuts(List.of(), "Tools");
            assertFalse(stripe.isVisible());
            assertNull(other.getParent());
        });
    }
}
