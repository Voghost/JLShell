package com.jlshell.ui.model;

import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkspaceTabsTest {
    @Test void selectionIndexSurvivesSessionTeardown() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var tabs = new WorkspaceTabs();
            assertEquals(-1, tabs.selectedIndex());
            var terminal = new WorkspacePage("Terminal");
            tabs.add(terminal);
            tabs.select(null);
            assertEquals(-1, tabs.selectedIndex());
            tabs.select(terminal);
            tabs.remove(terminal);
            assertEquals(-1, tabs.selectedIndex());
            tabs.add(terminal);
            tabs.add(new WorkspacePage("Files"));
            tabs.remove(terminal);
            assertEquals(0, tabs.selectedIndex());
            tabs.clear();
            assertEquals(-1, tabs.selectedIndex());
        });
    }
}
