package com.jlshell.ui.swing;

import java.awt.Dimension;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WindowsWorkbenchLayoutTest {
    @Test void snappedWindowSizeSurvivesRestartOnlyOnWindows() {
        var screen = new Dimension(1920, 1080);
        var defaultSize = new Dimension(1480, 920);
        assertEquals(new Dimension(500, 360), SwingWorkbench.restoredWindowSize("500x360", screen, true));
        assertEquals(defaultSize, SwingWorkbench.restoredWindowSize("500x360", screen, false));
        assertEquals(defaultSize, SwingWorkbench.restoredWindowSize("499x360", screen, true));
        assertEquals(defaultSize, SwingWorkbench.restoredWindowSize("500x359", screen, true));
        var smaller = new Dimension(560, 440);
        assertEquals(smaller, SwingWorkbench.restoredWindowSize("1200x800", smaller, true));
    }

    @Test void narrowWindowKeepsSpaceForTheEditorAndRestoresTheSidebarWhenItFits() {
        int available = 500 - 2 * 36 - 2; // 两侧入口和实色窗口边框
        int preferred = 380;
        int actual = SwingWorkbench.windowsSidebarWidth(available, preferred, false);
        assertTrue(actual >= 180);
        assertTrue(available - actual - 4 >= 220);
        assertEquals(0, SwingWorkbench.windowsSidebarWidth(available, preferred, true));
        assertEquals(180, SwingWorkbench.windowsSidebarWidth(624, preferred, true));
        assertEquals(preferred, SwingWorkbench.windowsSidebarWidth(1100, preferred, true));
    }

    @Test void longSelectorNamesShareTheHeaderAndRecoverTheirNaturalWidths() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var project = new ChevronButton("Very long project name ".repeat(5));
            var session = new ChevronButton("Very long session name ".repeat(5));
            var left = project.getPreferredSize();
            var right = session.getPreferredSize();
            SwingWorkbench.fitWindowsHeader(project, session, 221);
            assertEquals(110, project.getPreferredSize().width);
            assertEquals(111, session.getPreferredSize().width);
            project.setVisible(false);
            SwingWorkbench.fitWindowsHeader(project, session, 221);
            assertEquals(221, session.getPreferredSize().width);
            project.setVisible(true);
            SwingWorkbench.fitWindowsHeader(project, session, left.width + right.width);
            assertEquals(left, project.getPreferredSize());
            assertEquals(right, session.getPreferredSize());
        });
    }
}
