package com.jlshell.ui.swing;

import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.swing.idea.IdeaTooltipPopupFactory;
import com.jlshell.ui.theme.GlassStyle;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MenuGlassTest {
    private static final Rectangle BOUNDS = new Rectangle(220, 120, 120, 80);

    @Test void menuMixLiftsTheDefaultAndKeepsBothSliderEndpoints() {
        assertEquals(0f, MenuGlass.mix(0));
        assertEquals(.8f, MenuGlass.mix(GlassStyle.MAX_MENU));
        // Windows defaults to 12%, other platforms to 22%. Exercise both values on every host.
        assertEquals(.271875f, MenuGlass.mix(12), .00001f);
        assertEquals(.455f, MenuGlass.mix(22), .001f);
        assertEquals(com.formdev.flatlaf.util.SystemInfo.isWindows ? 12 : 22, GlassStyle.DEFAULT.menuTransparency());
        for (int value = 1; value <= GlassStyle.MAX_MENU; value++) {
            assertTrue(MenuGlass.mix(value) > MenuGlass.mix(value - 1));
        }
    }

    @Test void contextMenuInsideAnInteractivePopupInheritsOnlyMenuMaterial() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var host = new Host();
            WorkbenchGlass.setStyle(host, new GlassStyle(24, 35, GlassStyle.STRONG));
            var popup = new JRootPane();
            var content = new JPanel();
            popup.setContentPane(content);
            MenuGlass.inheritStyle(popup, host.surface);
            assertEquals(35, WorkbenchGlass.menuTransparency(content));
            assertEquals(GlassStyle.STRONG, WorkbenchGlass.strength(content));
            assertEquals(0, WorkbenchGlass.transparency(content));
            MenuGlass.inheritStyle(popup, null);
            assertEquals(0, WorkbenchGlass.menuTransparency(content));
        });
    }

    @Test void onlySamplesTheOwnerOnceAndRestoresPluginMenu() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var host = new Host();
            var menu = new JPopupMenu() {
                @Override protected void paintComponent(Graphics g) {
                    // Plugins can paint an opaque surface even when setOpaque(false).
                    g.setColor(Color.MAGENTA);
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
            };
            menu.setOpaque(false);
            menu.setBackground(Color.DARK_GRAY);
            menu.setBorder(BorderFactory.createEmptyBorder(8, 6, 6, 6));
            var border = menu.getBorder();
            var action = menu.add("Copy");
            action.setOpaque(true);
            boolean[] called = new boolean[1];
            action.addActionListener(e -> called[0] = true);
            menu.setPreferredSize(BOUNDS.getSize());
            menu.setSize(BOUNDS.getSize());
            menu.doLayout();
            var delegate = new PopupFactory() {
                @Override public Popup getPopup(Component owner, Component contents, int x, int y) {
                    assertSame(menu, contents);
                    return new Popup() {
                        @Override public void show() {}
                        @Override public void hide() {}
                    };
                }
            };
            var popup = new IdeaTooltipPopupFactory(delegate).getPopup(host.surface, menu, BOUNDS.x, BOUNDS.y);
            popup.show();
            try {
                assertFalse(action.isOpaque());
                assertEquals(border.getBorderInsets(menu), menu.getInsets());
                var output = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = output.createGraphics();
                try {
                    menu.printAll(g);
                    menu.printAll(g);
                } finally {
                    g.dispose();
                }
                assertEquals(1, host.paints);
                Color left = new Color(output.getRGB(16, 4)), right = new Color(output.getRGB(104, 4));
                assertTrue(left.getRed() > left.getBlue());
                assertTrue(right.getBlue() > right.getRed());
                action.doClick(0);
                assertTrue(called[0]);
            } finally {
                popup.hide();
            }
            assertSame(border, menu.getBorder());
            assertTrue(action.isOpaque());
        });
    }

    @Test void strengthControlsDiffusionAndUncoveredAreasUseTheTheme() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var host = new Host();
            WorkbenchGlass.setStyle(host, new GlassStyle(24, 80, GlassStyle.SOFT));
            Color soft = sample(host, BOUNDS, 46);
            WorkbenchGlass.setStyle(host, new GlassStyle(24, 80, GlassStyle.STRONG));
            Color strong = sample(host, BOUNDS, 46);
            assertTrue(strong.getBlue() > soft.getBlue());
            var edge = new Rectangle(40, BOUNDS.y, 120, 80);
            assertTrue(sample(host, edge, 8).getGreen() >= 253); // convolution rounding
            assertTrue(sample(host, edge, 100).getBlue() < 255);
        });
    }

    @Test void disabledOrDetachedMenusDoNotPaintTheOwner() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var host = new Host();
            assertNull(MenuGlass.backdrop(host.surface, new Rectangle(-400, 0, 50, 50), 0, Color.WHITE));
            WorkbenchGlass.setStyle(host, new GlassStyle(24, 0, GlassStyle.STANDARD));
            assertNull(MenuGlass.backdrop(host.surface, BOUNDS, 0, Color.WHITE));
            WorkbenchGlass.setStyle(host, GlassStyle.DEFAULT);
            host.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
            assertNull(MenuGlass.backdrop(host.surface, BOUNDS, 0, Color.WHITE));
            assertEquals(0, host.paints);
        });
    }

    @Test void failedPluginPaintDoesNotPreventTheNextSubmenuFromOpening() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var host = new Host() {
                @Override public void printAll(Graphics g) { throw new IllegalComponentStateException(); }
            };
            assertNull(MenuGlass.backdrop(host.surface, BOUNDS, 0, Color.WHITE));
            var next = new Host();
            var parent = new JPopupMenu();
            parent.setInvoker(next.surface);
            var submenu = new JMenu("More");
            parent.add(submenu);
            assertNotNull(MenuGlass.backdrop(submenu, BOUNDS, 0, Color.WHITE));
            assertEquals(1, next.paints);
        });
    }

    private static Color sample(Host host, Rectangle bounds, int x) {
        var texture = MenuGlass.backdrop(host.surface, bounds, 0, Color.WHITE);
        assertNotNull(texture);
        var output = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = output.createGraphics();
        try {
            g.setPaint(texture);
            g.fillRect(0, 0, bounds.width, bounds.height);
        } finally {
            g.dispose();
        }
        return new Color(output.getRGB(x, bounds.height / 2));
    }

    private static class Host extends JRootPane {
        private int paints;
        final JPanel surface = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                paints++;
                g.setColor(Color.RED);
                g.fillRect(0, 0, 180, getHeight());
                g.setColor(Color.BLUE);
                g.fillRect(180, 0, 180, getHeight());
            }
        };

        Host() {
            setContentPane(surface);
            setSize(360, 240);
            doLayout();
            putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            WorkbenchGlass.setStyle(this, GlassStyle.DEFAULT);
        }

        @Override public boolean isShowing() { return true; }
        @Override public Point getLocationOnScreen() { return new Point(100, 40); }
    }
}
