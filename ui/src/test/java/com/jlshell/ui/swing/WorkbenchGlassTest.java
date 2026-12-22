package com.jlshell.ui.swing;

import com.jlshell.terminal.model.GlassTransparency;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.theme.GlassStyle;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.image.BufferedImage;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorkbenchGlassTest {
    @Test void solidBarsKeepTheThemeColorsWhileTheBodyRemainsTranslucent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : new AppTheme[]{AppTheme.LIGHT, AppTheme.DARK}) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                var root = new JRootPane();
                var band = new JPanel();
                root.setContentPane(band);
                band.setSize(800, 30);
                WorkbenchGlass.setTransparency(root, GlassStyle.MAX_CHROME);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                var image = new BufferedImage(800, 90, BufferedImage.TYPE_INT_ARGB_PRE);
                var g = image.createGraphics();
                try {
                    WorkbenchGlass.paintSolidBar(band, g, true);
                    g.translate(0, 30);
                    WorkbenchGlass.paintFrame(band, g, false);
                    g.translate(0, 30);
                    WorkbenchGlass.paintSolidBar(band, g, false);
                } finally { g.dispose(); }
                assertEquals(SwingTheme.color("headerTint").getRGB(), image.getRGB(0, 0));
                assertEquals(SwingTheme.color("frame").getRGB(), image.getRGB(799, 29));
                for (int x = 0; x < 800; x++) {
                    assertEquals(255, image.getRGB(x, 15) >>> 24);
                    assertTrue((image.getRGB(x, 45) >>> 24) < 255);
                    assertEquals(SwingTheme.color("frame").getRGB(), image.getRGB(x, 75));
                }
            }
        });
    }

    @Test void glassResponsePreservesLayerRatiosAndSliderLimits() {
        for (int max : new int[]{GlassStyle.MAX_CHROME, GlassStyle.MAX_MENU, GlassTransparency.MAX_TERMINAL}) {
            assertEquals(0, GlassTransparency.effectivePercent(0, max));
            assertEquals(max, GlassTransparency.effectivePercent(max, max));
            for (int value = 1; value <= max; value++) {
                double actual = GlassTransparency.effectivePercent(value, max);
                assertTrue(actual > GlassTransparency.effectivePercent(value - 1, max));
                assertTrue(actual >= value && actual <= value + 7);
            }
        }
        assertEquals(30, GlassTransparency.effectivePercent(24, GlassStyle.MAX_CHROME));
        assertEquals(33.75, GlassTransparency.effectivePercent(27, GlassTransparency.MAX_TERMINAL));
        assertEquals(27.5, GlassTransparency.effectivePercent(22, GlassStyle.MAX_MENU));
        assertEquals(WorkbenchGlass.tint(Color.BLACK, GlassStyle.MAX_CHROME * .82).getAlpha(),
                WorkbenchGlass.surface(Color.BLACK, GlassStyle.MAX_CHROME, .82).getAlpha());
    }

    @Test void neutralSurfacesKeepTheirContrastAgainstOppositeBackgrounds() {
        Color dark = new Color(0x1E1F22), light = new Color(0xF7F8FA);
        for (var color : new Color[]{dark, light}) {
            assertSame(color, WorkbenchGlass.surface(color, 0));
            var adjusted = WorkbenchGlass.surface(color, 24);
            assertEquals(WorkbenchGlass.tint(color, 30).getAlpha(), adjusted.getAlpha());
            if (color == dark) assertTrue(adjusted.getGreen() < dark.getGreen());
            else assertTrue(adjusted.getGreen() > light.getGreen());
        }
    }

    @Test void nestedMenusFollowTheOriginalWindowEvenWhenItsChromeIsSolid() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var invoker = new JPanel();
            root.setContentPane(invoker);
            var menu = new javax.swing.JPopupMenu();
            menu.setInvoker(invoker);
            var nested = new javax.swing.JPopupMenu();
            nested.setInvoker(menu.add("Next"));
            var item = nested.add("Open");
            WorkbenchGlass.setStyle(root, new GlassStyle(0, 36, GlassStyle.STRONG));
            assertEquals(0, WorkbenchGlass.menuTransparency(item));
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            assertEquals(0, WorkbenchGlass.transparency(invoker));
            assertEquals(36, WorkbenchGlass.menuTransparency(item));
            assertEquals(GlassStyle.STRONG, WorkbenchGlass.strength(item));
        });
    }

    @Test void unusedTabStripKeepsTheSurfaceVisibleAfterThemeChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = new JRootPane();
            var tabs = new IslandTabbedPane();
            root.setContentPane(tabs);
            tabs.setOpaque(false);
            tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
            var actions = new JPanel();
            actions.setOpaque(false);
            tabs.putClientProperty("JTabbedPane.trailingComponent", actions);
            tabs.addTab("Local", new JPanel());
            tabs.setSize(500, 200);
            WorkbenchGlass.setTransparency(root, 44);
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            for (AppTheme theme : new AppTheme[]{AppTheme.LIGHT, AppTheme.DARK}) {
                SwingTheme.install(theme, "#3574f0", null, 13);
                SwingTheme.update(tabs);
                tabs.doLayout();
                assertFalse(actions.getParent().isOpaque());
                var image = new BufferedImage(500, 200, BufferedImage.TYPE_INT_ARGB_PRE);
                var g = image.createGraphics();
                try {
                    tabs.paint(g);
                    assertEquals(0, image.getRGB(350, 12) >>> 24);
                } finally { g.dispose(); }
            }
        });
    }

    @Test void chromeRequiresNativeSupportAndDoesNotAccumulateTint() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = new JRootPane();
            var sidebar = new IslandPanel(new BorderLayout(), "panel");
            root.setContentPane(sidebar);
            sidebar.setSize(120, 60);
            var image = new BufferedImage(120, 60, BufferedImage.TYPE_INT_ARGB_PRE);
            var g = image.createGraphics();
            try {
                WorkbenchGlass.setTransparency(root, 44);
                sidebar.paint(g);
                assertEquals(255, image.getRGB(40, 15) >>> 24);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                for (int i = 0; i < 3; i++) {
                    WorkbenchGlass.paintFrame(sidebar, g, false);
                    assertEquals(125, image.getRGB(50, 20) >>> 24);
                    WorkbenchGlass.paintFrame(sidebar, g, true);
                    int titleAlpha = image.getRGB(10, 5) >>> 24;
                    assertTrue(titleAlpha >= 125 && titleAlpha <= 145);
                    sidebar.paint(g);
                    assertEquals(148, image.getRGB(50, 20) >>> 24);
                    assertEquals(titleAlpha, image.getRGB(0, 0) >>> 24, 1, "rounded corner");
                }
                WorkbenchGlass.setTransparency(root, 0);
                sidebar.paint(g);
                assertEquals(255, image.getRGB(50, 20) >>> 24);
                assertEquals(Boolean.TRUE, root.getClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE));
                WorkbenchGlass.setTransparency(root, 85);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
                assertEquals(0, WorkbenchGlass.transparency(sidebar));
            } finally { g.dispose(); }
        });
    }
}
