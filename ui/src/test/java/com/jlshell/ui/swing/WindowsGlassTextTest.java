package com.jlshell.ui.swing;

import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.theme.AppTheme;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static java.awt.RenderingHints.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class WindowsGlassTextTest {
    @Test void treeUsesNeutralSmallTextAtOneToOneAfterChangingMonitors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = glassRoot();
            var tree = new JTree();
            root.setContentPane(tree);
            var row = new JLabel("开发 1342353356545   192.0.2.151");
            row.setUI(new WindowsTreeLabelUI(tree));
            row.setForeground(Color.WHITE);
            row.setSize(153, 28);
            var old = UIManager.get(KEY_TEXT_ANTIALIASING);
            try {
                for (var aa : new Object[]{VALUE_TEXT_ANTIALIAS_LCD_HRGB, VALUE_TEXT_ANTIALIAS_LCD_HBGR}) {
                    UIManager.put(KEY_TEXT_ANTIALIASING, aa);
                    var first = paint(row, 1);
                    paint(row, 1.25);
                    paint(row, 2);
                    var again = paint(row, 1);
                    int ink = 0;
                    for (int y = 0; y < row.getHeight(); y++) for (int x = 0; x < row.getWidth(); x++) {
                        int color = first.getRGB(x, y);
                        assertEquals(color, again.getRGB(x, y));
                        if ((color >>> 24) == 0) continue;
                        assertEquals(0xffffff, color & 0xffffff);
                        ink++;
                    }
                    assertTrue(ink > 100);
                }
            } finally { UIManager.put(KEY_TEXT_ANTIALIASING, old); }
        });
    }

    @Test void formFieldsPreserveEditingAndPasswordUiAcrossThemes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = glassRoot();
            var page = new JPanel();
            root.setContentPane(page);
            var host = new JTextField("192.0.2.151") {};
            var password = new JPasswordField();
            var original = password.getUI();
            var result = new JLabel("连接失败：Failed to establish SSH connection");
            result.putClientProperty("html.disable", true);
            page.add(host);
            page.add(password);
            page.add(result);
            IdeaFormStyle.applyTree(page);
            assertSame(original, password.getUI());
            host.setSize(180, 32);
            var document = host.getDocument();
            try {
                for (var theme : AppTheme.values()) {
                    SwingTheme.install(theme, "#3574f0", null, 13);
                    SwingTheme.update(page);
                    assertInstanceOf(WindowsGlassText.FieldUI.class, host.getUI());
                    assertInstanceOf(WindowsLabelUI.class, result.getUI());
                    assertTrue(password.echoCharIsSet());
                    assertTrue(Boolean.TRUE.equals(result.getClientProperty("html.disable")));
                    host.select(4, 7);
                    paint(host, 1);
                    assertEquals("0.2", host.getSelectedText());
                    host.setCaretPosition(0);
                    paint(host, 1);
                    paint(host, 1.25);
                    assertSame(document, host.getDocument());
                    assertEquals("192.0.2.151", host.getText());
                }
            } finally { SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13); }
        });
    }

    @Test void textProxyRespectsClipAndBypassesSolidHighDpiAndDisabledClearType() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = glassRoot();
            var body = new SwingWrappingLabel("指纹：01:23:45:67:89");
            root.setContentPane(body);
            var image = new BufferedImage(200, 42, BufferedImage.TYPE_INT_ARGB_PRE);
            var g = image.createGraphics();
            var old = UIManager.put(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            try {
                var text = WindowsGlassText.wrap(body, g, Color.BLACK);
                assertInstanceOf(WindowsGlassText.class, text);
                var part = text.create(8, 2, 100, 28);
                try {
                    part.setColor(Color.WHITE);
                    part.setFont(body.getFont());
                    part.drawString(body.getText(), 0, 17);
                } finally { part.dispose(); }
                int ink = 0;
                for (int y = 0; y < 42; y++) for (int x = 0; x < 200; x++) {
                    if ((image.getRGB(x, y) >>> 24) == 0) continue;
                    assertTrue(x >= 8 && x < 108 && y >= 2 && y < 30);
                    ink++;
                }
                assertTrue(ink > 50);
                g.scale(1.25, 1.25);
                assertSame(g, WindowsGlassText.wrap(body, g, Color.BLACK));
                g.scale(.8, .8);
                UIManager.put(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_ON);
                assertSame(g, WindowsGlassText.wrap(body, g, Color.BLACK));
                UIManager.put(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_LCD_HRGB);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
                assertSame(g, WindowsGlassText.wrap(body, g, Color.BLACK));
            } finally {
                g.dispose();
                UIManager.put(KEY_TEXT_ANTIALIASING, old);
            }
        });
    }

    private static JRootPane glassRoot() {
        var root = new JRootPane();
        root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
        WorkbenchGlass.setTransparency(root, 16);
        return root;
    }

    private static BufferedImage paint(JComponent c, double scale) {
        var image = new BufferedImage((int) (c.getWidth() * scale), (int) (c.getHeight() * scale),
                BufferedImage.TYPE_INT_ARGB_PRE);
        var g = image.createGraphics();
        try {
            g.scale(scale, scale);
            c.paint(g);
        } finally { g.dispose(); }
        return image;
    }
}
