package com.jlshell.ui.swing;

import com.jlshell.terminal.model.GlassTransparency;
import com.jlshell.terminal.model.TerminalColorScheme;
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
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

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
        for (int max : new int[]{GlassStyle.MAX_CHROME, GlassTransparency.MAX_TERMINAL}) {
            assertEquals(0, GlassTransparency.darkSurfacePercent(0, max));
            assertEquals(max, GlassTransparency.darkSurfacePercent(max, max));
            for (int value = 1; value <= max; value++) {
                double actual = GlassTransparency.darkSurfacePercent(value, max);
                assertTrue(actual > GlassTransparency.darkSurfacePercent(value - 1, max));
                if (!OS.MAC.isCurrentOs()) assertEquals(GlassTransparency.effectivePercent(value, max), actual);
            }
        }
        assertEquals(WorkbenchGlass.tint(Color.BLACK, GlassStyle.MAX_CHROME * .82).getAlpha(),
                WorkbenchGlass.surface(Color.BLACK, GlassStyle.MAX_CHROME, .82).getAlpha());
    }

    @Test void darkGlassKeepsThePaletteAndLightGlassStillLiftsTheBackground() {
        Color dark = new Color(0x1E1F22), light = new Color(0xF7F8FA);
        for (var color : new Color[]{dark, light}) {
            assertSame(color, WorkbenchGlass.surface(color, 0));
            var adjusted = WorkbenchGlass.surface(color, 24);
            if (color == dark) {
                assertEquals(OS.MAC.isCurrentOs() ? 227 : 179, adjusted.getAlpha());
            } else {
                assertEquals(WorkbenchGlass.tint(color, 30).getAlpha(), adjusted.getAlpha());
                assertTrue(adjusted.getGreen() > light.getGreen());
            }
        }
        for (int rgb : new int[]{0x191a1d, 0x1e1f22, 0x25282c, 0x343e60}) {
            for (int percent : new int[]{16, 24, GlassStyle.MAX_CHROME}) {
                var panel = WorkbenchGlass.surface(new Color(rgb), percent, .82);
                assertEquals(rgb, panel.getRGB() & 0xffffff);
                assertTrue(panel.getAlpha() < 255);
            }
        }
    }

    @Test @EnabledOnOs(OS.MAC)
    void whiteWindowBehindDarkGlassDoesNotWashOutTheWorkbench() {
        var panel = WorkbenchGlass.surface(new Color(0x191a1d), 24, .82);
        var terminal = TerminalColorScheme.dark().withOpacity(.73).glassTint();
        var frame = WorkbenchGlass.surface(new Color(0x25282c), 24);
        // Approximate the standard Dark Aqua material over a white and a dark page.
        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setColor(new Color(0x787878));
            g.fillRect(0, 0, 3, 1);
            g.setColor(new Color(0x1e1f22));
            g.fillRect(0, 1, 3, 1);
            int x = 0;
            for (Color surface : new Color[]{panel, terminal, frame}) {
                g.setColor(surface);
                g.fillRect(x++, 0, 1, 2);
            }
        } finally { g.dispose(); }
        int previous = 0;
        for (int x = 0; x < 3; x++) {
            int white = new Color(image.getRGB(x, 0)).getGreen();
            int dark = new Color(image.getRGB(x, 1)).getGreen();
            assertTrue(white >= previous + 4, "keep sidebar, terminal and frame distinct");
            assertTrue(white > dark && white - dark <= 12, "retain glass with limited brightness swing");
            previous = white;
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
                    int frameAlpha = WorkbenchGlass.surface(SwingTheme.color("frame"), 44).getAlpha();
                    assertEquals(frameAlpha, image.getRGB(50, 20) >>> 24);
                    WorkbenchGlass.paintFrame(sidebar, g, true);
                    int titleAlpha = image.getRGB(10, 5) >>> 24;
                    int panelAlpha = WorkbenchGlass.surface(SwingTheme.color("panel"), 44, .82).getAlpha();
                    assertTrue(titleAlpha >= frameAlpha && titleAlpha < panelAlpha);
                    sidebar.paint(g);
                    assertEquals(panelAlpha, image.getRGB(50, 20) >>> 24);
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
