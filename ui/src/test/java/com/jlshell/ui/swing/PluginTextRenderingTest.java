package com.jlshell.ui.swing;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.Graphics2DProxy;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.swing.idea.IdeaTooltipPopupFactory;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.ImageObserver;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static java.awt.RenderingHints.*;
import static org.junit.jupiter.api.Assertions.*;

class PluginTextRenderingTest {
    @Test void htmlTablesAndLateRowsUseTheSamePaintPassWithoutChangingTheirDocument() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var host = new PluginPanel(new BorderLayout());
            var root = new JRootPane();
            root.setContentPane(host);
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            var oldAA = UIManager.put(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            var oldCanvas = UIManager.put("JLShell.canvas", Color.BLACK);
            try {
                var html = new JEditorPane("text/html", """
                        <html><body style="font-size:13pt;color:#eeeeee">待办 Tasks
                        <table><tr><th>主机</th><th>CPU</th></tr>
                        <tr><td>测试节点</td><td>82.4%</td></tr></table></body></html>""");
                html.putClientProperty("jlshell.plugin.glassAware", true);
                html.setEditable(false);
                html.setOpaque(false);
                html.setBorder(null);
                var document = html.getDocument();
                var ui = html.getUI();
                host.add(html);
                host.setSize(340, 150);
                host.doLayout();
                for (double scale : new double[]{1, 1.25, 1.5, 2, 1}) {
                    var image = new BufferedImage(680, 300, BufferedImage.TYPE_INT_ARGB_PRE);
                    var calls = new AtomicInteger();
                    var g = new ImageCounter(image.createGraphics(), calls);
                    try {
                        g.scale(scale, scale);
                        var transform = g.getTransform();
                        Graphics layer = WindowsGlassText.plugin(host, g);
                        assertInstanceOf(WindowsGlassText.class, layer);
                        assertSame(layer, WindowsGlassText.plugin(host, layer));
                        html.paint(layer);
                        assertTrue(calls.get() >= 5, "HTML/table text bypassed the renderer at " + scale);
                        assertEquals(transform, g.getTransform());
                    } finally { g.dispose(); }
                }
                assertSame(document, html.getDocument());
                assertSame(ui, html.getUI());
                assertTrue(html.getText().contains("82.4%"));
            } finally {
                UIManager.put(KEY_TEXT_ANTIALIASING, oldAA);
                UIManager.put("JLShell.canvas", oldCanvas);
            }
        });
    }

    @Test void clippedRepaintsDoNotMoveGlyphsOrLeavePixelsFromPreviousRuns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var page = new JPanel();
            root.setContentPane(page);
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            Object oldAA = UIManager.put(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_LCD_HBGR);
            Object oldCanvas = UIManager.put("JLShell.canvas", Color.BLACK);
            try {
                for (double scale : new double[]{1, 1.25, 1.5, 2}) {
                    var full = render(page, scale, 0);
                    var partial = render(page, scale, 19);
                    int ink = 0;
                    for (int y = 0; y < full.getHeight(); y++) {
                        for (int x = 0; x < full.getWidth(); x++) {
                            int color = partial.getRGB(x, y);
                            if (x < (19 + 4) * scale - 1) assertEquals(0, color);
                            if (x > (19 + 5) * scale) assertEquals(full.getRGB(x, y), color);
                            if (color >>> 24 != 0) {
                                assertEquals(0xffffff, color & 0xffffff);
                                ink++;
                            }
                        }
                    }
                    assertTrue(ink > 50);
                }
            } finally {
                UIManager.put(KEY_TEXT_ANTIALIASING, oldAA);
                UIManager.put("JLShell.canvas", oldCanvas);
            }
        });
    }

    private static BufferedImage render(JComponent page, double scale, int clip) {
        var image = new BufferedImage(480, 90, BufferedImage.TYPE_INT_ARGB_PRE);
        var g = image.createGraphics();
        try {
            g.scale(scale, scale);
            g.translate(4, 3);
            var layer = WindowsGlassText.plugin(page, g);
            var copy = layer.create(0, 0, 224, 36);
            try {
                copy.clipRect(clip, 0, 210, 36);
                copy.setFont(new Font(Font.DIALOG, Font.PLAIN, 13));
                copy.setColor(Color.WHITE);
                copy.drawString("中文 Host 192.0.2.100", 3, 14);
                copy.drawChars("CPU    ".toCharArray(), 0, 7, 3, 30);
            } finally { copy.dispose(); }
        } finally { g.dispose(); }
        return image;
    }

    @Test void saturatedAndTranslucentColoursUseTheOriginalRenderer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var page = new JPanel();
            root.setContentPane(page);
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            Object oldAA = UIManager.put(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            Object oldCanvas = UIManager.put("JLShell.canvas", Color.BLACK);
            var image = new BufferedImage(220, 64, BufferedImage.TYPE_INT_ARGB_PRE);
            var count = new AtomicInteger();
            var g = new ImageCounter(image.createGraphics(), count);
            try {
                var layer = WindowsGlassText.plugin(page, g);
                layer.setFont(new Font(Font.DIALOG, Font.PLAIN, 13));
                layer.setColor(Color.RED);
                layer.drawString("Error", 2, 16);
                layer.setColor(new Color(210, 210, 210, 120));
                layer.drawString("Pending", 2, 34);
                assertEquals(0, count.get());
                assertTrue(java.util.Arrays.stream(image.getRGB(0, 0, 90, 18, null, 0, 90))
                        .anyMatch(pixel -> (pixel >>> 24) > 190 && (pixel & 0xffffff) == 0xff0000));
                layer.setColor(Color.WHITE);
                layer.drawString("🚀", 120, 52);
                assertEquals(0, count.get());
                layer.drawString("Normal", 2, 52);
                assertEquals(1, count.get());
            } finally {
                UIManager.put(KEY_TEXT_ANTIALIASING, oldAA);
                UIManager.put("JLShell.canvas", oldCanvas);
                g.dispose();
            }
        });
    }

    @Test void solidWindowsAndDisabledClearTypeRetainSwingDrawing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var page = new JPanel();
            root.setContentPane(page);
            var g = new BufferedImage(128, 32, BufferedImage.TYPE_INT_ARGB_PRE).createGraphics();
            Object old = UIManager.put(KEY_TEXT_ANTIALIASING, VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            try {
                assertSame(g, WindowsGlassText.plugin(page, g));
                assertSame(VALUE_TEXT_ANTIALIAS_LCD_HRGB, g.getRenderingHint(KEY_TEXT_ANTIALIASING));
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                for (Object hint : new Object[]{VALUE_TEXT_ANTIALIAS_OFF, VALUE_TEXT_ANTIALIAS_ON,
                        VALUE_TEXT_ANTIALIAS_LCD_VRGB}) {
                    UIManager.put(KEY_TEXT_ANTIALIASING, hint);
                    assertSame(g, WindowsGlassText.plugin(page, g));
                    assertSame(hint, g.getRenderingHint(KEY_TEXT_ANTIALIASING));
                }
            } finally {
                UIManager.put(KEY_TEXT_ANTIALIASING, old);
                g.dispose();
            }
        });
    }

    @Test void menuAndSubmenuKeepTheOriginalInvokerUiAndPopupOptions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var host = new PluginPanel(new BorderLayout());
            root.setContentPane(host);
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            var button = new JButton();
            host.add(button);
            var menu = new JPopupMenu();
            menu.setInvoker(button);
            var row = menu.add("新建会话");
            var scrollbar = new JScrollBar();
            scrollbar.setFocusable(false);
            menu.add(scrollbar);
            menu.setFocusable(true);
            var border = menu.getBorder();
            var ui = row.getUI();
            String key = FlatClientProperties.POPUP_FORCE_HEAVY_WEIGHT;
            assertTrue(MenuGlass.inPlugin(row));
            assertTrue(MenuGlass.needsOpaquePopup(row));
            var factory = new IdeaTooltipPopupFactory(new PopupFactory() {
                @Override public Popup getPopup(Component owner, Component contents, int x, int y) {
                    assertSame(menu, contents);
                    assertEquals(!SystemInfo.isWindows, menu.isFocusable());
                    assertEquals(SystemInfo.isWindows ? Boolean.TRUE : null, menu.getClientProperty(key));
                    return new Popup() { public void show() {} public void hide() {} };
                }
            });
            Popup popup = factory.getPopup(button, menu, 0, 0);
            assertNull(menu.getClientProperty(key));
            assertTrue(menu.isFocusable());
            popup.show();
            try {
                assertSame(ui, row.getUI());
                assertSame(menu, row.getParent());
            } finally { popup.hide(); }
            assertSame(border, menu.getBorder());
            host.remove(button);
            assertFalse(MenuGlass.inPlugin(row));
        });
    }

    // Count only text masks emitted by WindowsGlassText, not the HTML view's background draws.
    private static final class ImageCounter extends Graphics2DProxy {
        private final AtomicInteger calls;
        ImageCounter(Graphics2D g, AtomicInteger calls) { super(g); this.calls = calls; }
        @Override public Graphics create() { return new ImageCounter((Graphics2D) super.create(), calls); }
        @Override public Graphics create(int x, int y, int w, int h) {
            return new ImageCounter((Graphics2D) super.create(x, y, w, h), calls);
        }
        @Override public boolean drawImage(Image image, int x, int y, int right, int bottom,
                int sx, int sy, int sr, int sb, ImageObserver observer) {
            calls.incrementAndGet();
            return super.drawImage(image, x, y, right, bottom, sx, sy, sr, sb, observer);
        }
    }
}
