package com.jlshell.ui.swing;

import com.jlshell.ui.theme.AppTheme;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WindowsRenderingTest {
    @Test void monitorChangeInvalidatesNestedPreferredSizesWithoutReplacingUis() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var outer = new JPanel(new BorderLayout());
            var row = Box.createHorizontalBox();
            var metrics = new Dimension(120, 22);
            JLabel label = new JLabel("连接列表") {
                @Override public Dimension getPreferredSize() { return new Dimension(metrics); }
            };
            row.add(label);
            outer.add(row);
            var ui = label.getUI();
            assertEquals(120, outer.getPreferredSize().width);
            metrics.width = 148;
            SwingTheme.invalidateMetrics(outer);
            assertEquals(148, outer.getPreferredSize().width);
            assertSame(ui, label.getUI());
        });
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void settingsLabelsKeepNeutralEdgesAndScaleWithTheCurrentScreen() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var aa = RenderingHints.KEY_TEXT_ANTIALIASING;
            var previous = UIManager.put(aa, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            try {
                var root = new JRootPane();
                root.putClientProperty(com.jlshell.terminal.support.RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                WorkbenchGlass.setTransparency(root, 16);
                var label = new JLabel("设置  SSH  192.0.2.1");
                root.getContentPane().add(label);
                label.setForeground(SwingTheme.color("secondary"));
                SettingsStyle.controls(label);
                assertEquals(SwingTheme.color("secondary"), label.getForeground());
                label.setSize(256, 40);
                for (var theme : new AppTheme[]{AppTheme.DARK, AppTheme.LIGHT}) {
                    int size = theme == AppTheme.DARK ? 13 : 17;
                    SwingTheme.install(theme, "#3574f0", null, size);
                    SwingTheme.update(label);
                    assertInstanceOf(WindowsLabelUI.class, label.getUI());
                    assertEquals(size, label.getFont().getSize());
                    label.setForeground(theme == AppTheme.DARK ? Color.WHITE : Color.BLACK);
                    for (double scale : new double[]{1.25, 1, 1.5, 1.75, 2, 1.25}) {
                        var image = new BufferedImage((int) (256 * scale), (int) (40 * scale), BufferedImage.TYPE_INT_ARGB);
                        var g = image.createGraphics();
                        try {
                            g.scale(scale, scale);
                            label.paint(g);
                        } finally { g.dispose(); }
                        int rightmost = 0;
                        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                            int rgb = image.getRGB(x, y);
                            if ((rgb >>> 24) == 0) continue;
                            assertEquals(rgb & 255, rgb >> 8 & 255);
                            assertEquals(rgb & 255, rgb >> 16 & 255);
                            rightmost = Math.max(rightmost, x);
                        }
                        double width = label.getFontMetrics(label.getFont()).stringWidth(label.getText()) * scale;
                        assertEquals(width, rightmost, width * .15);
                    }
                }
            } finally {
                UIManager.put(aa, previous);
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            }
        });
    }

    @Test void welcomeCardsRetainCornersAndAlphaAcrossLiveResizeAndThemeChanges() {
        var painter = new WelcomeCardPainter();
        for (double scale : new double[]{1, 1.25}) {
            for (Color paper : new Color[]{Color.GRAY, new Color(100, 80, 50, 60), Color.WHITE}) {
                for (int width : new int[]{373, 267}) {
                    var expected = new BufferedImage(480, 300, BufferedImage.TYPE_INT_ARGB_PRE);
                    var actual = new BufferedImage(480, 300, BufferedImage.TYPE_INT_ARGB_PRE);
                    for (var image : new BufferedImage[]{expected, actual}) {
                        var g = image.createGraphics();
                        try {
                            g.setColor(new Color(50, 60, 75));
                            g.fillRect(0, 0, 480, 300);
                            g.scale(scale, scale);
                            painter.paint(g, width, 230, paper, new Color(205, 206, 212, 40), image == actual);
                        } finally { g.dispose(); }
                    }
                    for (int y = 0; y < 300; y++) for (int x = 0; x < 480; x++) {
                        int a = expected.getRGB(x, y), b = actual.getRGB(x, y);
                        if (a == b) continue;
                        // One extra premultiplied-alpha rounding step at the cached edge.
                        for (int shift = 0; shift < 32; shift += 8)
                            assertTrue(Math.abs((a >> shift & 255) - (b >> shift & 255)) <= (scale == 1 ? 1 : 0));
                    }
                }
            }
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void workbenchFillsTheRailsEvenWhenTheNativePeerClearedContentOpacity() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    p -> {}, s -> {}, p -> {}, c -> {}, t -> {}, (t, i) -> {}, (s, p) -> {},
                    (s, reply) -> reply.accept(java.util.List.of()), (t, reply) -> reply.accept(java.util.List.of()));
            try (var view = new SwingWorkbench(actions, java.util.Map.of(), false)) {
                var pane = (JComponent) view.frame().getContentPane();
                pane.setSize(860, 560);
                pane.setOpaque(false);
                var image = new BufferedImage(860, 560, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = image.createGraphics();
                try {
                    g.setClip(0, 180, 860, 16);
                    pane.paint(g);
                } finally { g.dispose(); }
                for (int x = 0; x < image.getWidth(); x++) assertEquals(255, image.getRGB(x, 188) >>> 24);
                assertEquals(0, image.getRGB(5, 170));
            }
        });
    }

    @Test void systemFontCanReplaceCustomFontWithoutFreezingControlDefaults() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            Font original = UIManager.getFont("Label.font");
            try {
                SwingTheme.install(AppTheme.DARK, "#3574f0", Font.MONOSPACED, 17);
                for (String key : new String[]{"Label.font", "Button.font", "Tree.font", "Menu.font"}) {
                    Font font = UIManager.getFont(key);
                    assertEquals(17, font.getSize(), key);
                    assertEquals(Font.MONOSPACED, font.getFamily(), key);
                }
                SwingTheme.install(AppTheme.DARK, "#3574f0", "System", 13);
                assertEquals(original, UIManager.getFont("Label.font"));
                assertEquals(original.getFamily(), SwingTheme.resolveFont("", 13).getFamily());
            } finally { SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13); }
        });
    }

    @Test void opaqueIslandsKeepAFullTextClipAndPaintAllFourCorners() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var panel = new IslandPanel(new BorderLayout(), "panel", "frame");
            var painted = new AtomicBoolean();
            panel.add(new JComponent() {
                @Override protected void paintComponent(Graphics g) {
                    painted.set(true);
                    assertTrue(g.getClip().contains(0, 0, getWidth(), getHeight()));
                    g.setColor(Color.RED);
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
            });
            panel.setSize(100, 54);
            panel.doLayout();
            var image = new BufferedImage(100, 54, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            try { panel.paint(g); } finally { g.dispose(); }
            assertTrue(painted.get());
            for (int x : new int[]{0, 99}) for (int y : new int[]{0, 53}) {
                assertEquals(SwingTheme.color("frame").getRGB(), image.getRGB(x, y));
            }
            assertEquals(Color.RED.getRGB(), image.getRGB(50, 0));
        });
    }

    @Test void solidBarsRenderAtDeviceResolutionAndRespectPartialRepaints() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var bar = new WorkbenchBar(new BorderLayout()) {
                @Override protected boolean isPaintingOrigin() { return true; }
                @Override protected void paintComponent(Graphics g) {
                    assertEquals(Transparency.OPAQUE, ((Graphics2D) g).getDeviceConfiguration().getColorModel().getTransparency());
                    g.setColor(getBackground());
                    g.fillRect(0, 0, getWidth(), getHeight());
                    g.setColor(Color.BLACK);
                    g.fillRect(40, 0, 4, getHeight());
                }
            };
            bar.setSize(100, 32);
            for (double scale : new double[]{1, 1.25, 1.5, 1.75, 2}) {
                var image = new BufferedImage(220, 90, BufferedImage.TYPE_INT_ARGB);
                var g = image.createGraphics();
                try {
                    g.scale(scale, scale);
                    g.translate(3, 3);
                    g.setClip(0, 0, 100, 32);
                    bar.setBackground(Color.WHITE);
                    bar.paint(g);
                    bar.setBackground(Color.BLUE);
                    g.setClip(5, 5, 15, 12);
                    bar.paint(g);
                    assertEquals(Color.BLUE.getRGB(), image.getRGB((int) (12 * scale), (int) (12 * scale)));
                    assertEquals(Color.WHITE.getRGB(), image.getRGB((int) (32 * scale), (int) (12 * scale)));
                    int black = 0;
                    for (int x = 0; x < image.getWidth(); x++) if (image.getRGB(x, 25) == Color.BLACK.getRGB()) black++;
                    assertEquals((int) (4 * scale), black);
                } finally { g.dispose(); }
            }
        });
    }

    @Test void glassIslandsKeepTransparentCornersAndLcdTextLeavesNoSolidRectangle() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var aa = RenderingHints.KEY_TEXT_ANTIALIASING;
            var previous = UIManager.put(aa, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            try {
                var root = new JRootPane();
                root.putClientProperty(com.jlshell.terminal.support.RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                WorkbenchGlass.setTransparency(root, 16);
                var panel = new IslandPanel(null, "panel", "frame");
                root.setContentPane(panel);
                var tree = new JTree();
                panel.add(tree);
                var label = new JLabel("Test 192.0.2.10");
                label.setUI(new WindowsTreeLabelUI(tree));
                label.setBounds(10, 8, 160, 24);
                panel.add(label);
                panel.setSize(180, 40);
                for (double scale : new double[]{1, 1.25, 1.5, 1.75, 2}) {
                    var image = new BufferedImage((int) (180 * scale), (int) (40 * scale), BufferedImage.TYPE_INT_ARGB);
                    var graphics = image.createGraphics();
                    try {
                        graphics.scale(scale, scale);
                        graphics.setClip(0, 0, 180, 40);
                        panel.paint(graphics);
                        panel.paint(graphics);
                    } finally { graphics.dispose(); }
                    int alpha = WorkbenchGlass.surface(SwingTheme.color("panel"), 16, .82).getAlpha();
                    assertEquals(WorkbenchGlass.surface(SwingTheme.color("frame"), 16).getAlpha(), image.getRGB(0, 0) >>> 24);
                    int ink = 0;
                    for (int y = (int) (8 * scale); y < 32 * scale; y++) {
                        assertEquals(alpha, image.getRGB((int) (155 * scale), y) >>> 24);
                        for (int x = (int) (10 * scale); x < 110 * scale; x++) {
                            if ((image.getRGB(x, y) >>> 24) > alpha) ink++;
                        }
                    }
                    assertTrue(ink > 35 && ink < 1100 * scale * scale, "unexpected coverage " + ink);
                }
            } finally { UIManager.put(aa, previous); }
        });
    }
}
