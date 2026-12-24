package com.jlshell.ui.theme;

import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.swing.SwingTheme;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ThemeStylesheetTest {
    @Test void darkWorkbenchSeparatesFocusedAndInactiveSurfaces() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, AccentColor.SKY.color(), null, 13);
            var panel = SwingTheme.color("panel");
            var canvas = SwingTheme.color("canvas");
            var frame = SwingTheme.color("frame");
            assertEquals(new java.awt.Color(0x191a1d), panel);
            assertEquals(new java.awt.Color(0x1e1f22), canvas);
            assertEquals(new java.awt.Color(0x25282c), frame);
            assertEquals(panel, javax.swing.UIManager.getColor("Tree.background"));
            assertEquals(canvas, com.jlshell.terminal.model.TerminalColorScheme.dark().background());
            assertEquals(frame, SwingTheme.color("tabInactiveSelection"));
            assertEquals(new java.awt.Color(0x33353a), javax.swing.UIManager.getColor("Tree.selectionInactiveBackground"));
            var active = javax.swing.UIManager.getColor("Tree.selectionBackground");
            assertTrue(active.getBlue() - active.getRed() > 50);
            var rail = SwingTheme.color("railSelection");
            assertTrue(rail.getBlue() - rail.getRed() < 20);
            assertTrue(luminance(rail) > luminance(SwingTheme.color("railHover")));
            assertTrue(luminance(SwingTheme.color("railHover")) > luminance(frame));
        }).get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test void bothNativePalettesProvideReadableTextAndSharedColors() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            for (AppTheme theme : AppTheme.values()) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                var text = javax.swing.UIManager.getColor("Label.foreground");
                var background = javax.swing.UIManager.getColor("Panel.background");
                assertNotNull(text); assertNotNull(background);
                assertTrue(Math.abs(luminance(text) - luminance(background)) > .35);
                assertNotNull(SwingTheme.color("secondary"));
            }
        }).get(10, java.util.concurrent.TimeUnit.SECONDS);
    }
    @Test void switchingAccentUpdatesSelectionsAndCustomSurfacesOnBothThemes() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var keys = java.util.List.of("Component.focusColor", "Tree.selectionBackground",
                    "Table.selectionBackground", "List.selectionBackground", "TextField.selectionBackground",
                    "JLShell.tabSelection", "JLShell.tabBorder", "JLShell.popupSelection",
                    "JLShell.railSelection", "JLShell.formLink", "JLShell.headerTint");
            for (AppTheme theme : AppTheme.values()) {
                SwingTheme.install(theme, "#8b5cf6", null, 13);
                var before = keys.stream().map(javax.swing.UIManager::getColor).toList();
                SwingTheme.install(theme, "#008577", null, 13);
                for (int i = 0; i < keys.size(); i++) {
                    String key = keys.get(i);
                    var after = javax.swing.UIManager.getColor(key);
                    assertNotNull(after, key);
                    assertNotEquals(before.get(i), after, key);
                }
            }
        }).get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static double luminance(java.awt.Color color) {
        return (.2126 * color.getRed() + .7152 * color.getGreen() + .0722 * color.getBlue()) / 255;
    }
}
