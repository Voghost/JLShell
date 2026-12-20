package com.jlshell.ui.swing;

import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.model.WorkspacePage;
import com.jlshell.ui.theme.AppTheme;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.image.BufferedImage;
import javax.swing.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PluginGlassTest {
    @Test void customPluginOwnsItsSurfacesOnlyWhileMountedOnGlass() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = glassRoot();
            var page = new JPanel();
            root.setContentPane(page);
            PluginGlass.attach(page);
            var chat = new JPanel();
            chat.putClientProperty("jlshell.plugin.glassAware", true);
            var editor = new JPanel();
            chat.add(editor);
            page.add(chat);
            assertEquals(Boolean.TRUE, chat.getClientProperty("jlshell.plugin.glassActive"));
            assertTrue(chat.isOpaque());
            assertTrue(editor.isOpaque());
            WorkbenchGlass.setTransparency(root, 0);
            assertNull(chat.getClientProperty("jlshell.plugin.glassActive"));
            WorkbenchGlass.setTransparency(root, 35);
            assertEquals(Boolean.TRUE, chat.getClientProperty("jlshell.plugin.glassActive"));
            page.remove(chat);
            assertNull(chat.getClientProperty("jlshell.plugin.glassActive"));
            page.add(chat);
            PluginGlass.detach(page);
            assertNull(chat.getClientProperty("jlshell.plugin.glassActive"));
        });
    }

    @Test void sessionPluginTracksNativeBackdropAndReleasesListenersOnClose() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = new JRootPane();
            var content = new JPanel(new BorderLayout());
            var scroll = new JScrollPane(new JPanel());
            scroll.setOpaque(true);
            content.add(scroll);
            var tab = new WorkspacePage("Plugin");
            tab.setContent(() -> content);
            int listeners = root.getPropertyChangeListeners(WorkbenchGlass.STYLE).length;
            var page = SwingPluginPage.prepare(tab).factory().get();
            root.setContentPane(page);
            WorkbenchGlass.setTransparency(root, 44);
            assertTrue(content.isOpaque(), "native backdrop unavailable");
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            assertFalse(page.isOpaque());
            assertFalse(content.isOpaque());
            assertFalse(scroll.isOpaque());
            assertFalse(scroll.getViewport().isOpaque());
            assertFalse(scroll.getViewport().getView().isOpaque());
            page.setSize(260, 180);
            page.doLayout();
            content.doLayout();
            scroll.doLayout();
            scroll.getViewport().doLayout();
            assertEquals(0, centerAlpha(page));
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
            assertTrue(content.isOpaque());
            root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
            assertFalse(content.isOpaque());
            page.close();
            assertTrue(content.isOpaque());
            assertTrue(scroll.isOpaque());
            assertEquals(listeners, root.getPropertyChangeListeners(WorkbenchGlass.STYLE).length);
        });
    }

    @Test void lateContentAndThemeChangesKeepAccentAndEditorSurfacesIntact() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = glassRoot();
            var page = new JPanel();
            root.setContentPane(page);
            PluginGlass.attach(page);
            PluginGlass.attach(page);
            var body = new JPanel();
            var list = new JList<>(new String[]{"First"});
            list.setSelectedIndex(0);
            var selected = list.getSelectionBackground();
            var editor = new JTextPane();
            var editorColor = editor.getBackground();
            var card = new JPanel();
            card.setBackground(Color.ORANGE);
            var fixedPalette = new JPanel();
            fixedPalette.setBackground(new Color(UIManager.getColor("Panel.background").getRGB()));
            body.add(list);
            body.add(editor);
            body.add(card);
            body.add(fixedPalette);
            page.add(body);
            assertFalse(body.isOpaque());
            assertFalse(fixedPalette.isOpaque());
            assertTrue(editor.isOpaque());
            assertSame(editorColor, editor.getBackground());
            assertSame(selected, list.getSelectionBackground());
            assertEquals(0, list.getSelectedIndex());
            assertTrue(card.isOpaque());
            card.setBackground(UIManager.getColor("TextPane.background"));
            assertFalse(card.isOpaque());
            card.setBackground(Color.BLUE);
            assertTrue(card.isOpaque());
            try {
                SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
                SwingTheme.update(page);
                assertFalse(body.isOpaque());
                assertTrue(fixedPalette.isOpaque(), "dark card keeps its dark backdrop in a light theme");
                assertEquals(Color.BLUE, card.getBackground());
                assertTrue(card.isOpaque());
                page.remove(body);
                assertTrue(body.isOpaque());
                var independent = new JPanel();
                body.add(independent);
                assertTrue(independent.isOpaque());
                WorkbenchGlass.setTransparency(root, 0);
                assertTrue(page.isOpaque());
                WorkbenchGlass.setTransparency(root, 50);
                assertFalse(page.isOpaque());
                PluginGlass.detach(page);
                assertTrue(page.isOpaque());
            } finally {
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            }
        });
    }

    @Test void customSidebarFollowsWindowAndRestoresItsOwnBackground() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var root = glassRoot();
            var host = new JPanel();
            var sidebar = new JPanel() {
                @Override protected void paintComponent(Graphics g) {
                    g.setColor(getBackground());
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
            };
            sidebar.setOpaque(false);
            sidebar.setSize(20, 20);
            var original = UIManager.getColor("TextPane.background");
            sidebar.setBackground(original);
            host.add(sidebar);
            PluginGlass.attach(sidebar);
            root.setContentPane(host);
            int alpha = centerAlpha(sidebar);
            assertTrue(alpha > 0 && alpha < 255);
            root.setContentPane(new JPanel());
            assertSame(original, sidebar.getBackground());
            assertFalse(sidebar.isOpaque());
            root.setContentPane(host);
            assertTrue(sidebar.getBackground().getAlpha() < 255);
            sidebar.setBackground(Color.BLUE);
            PluginGlass.detach(sidebar);
            assertSame(Color.BLUE, sidebar.getBackground());
        });
    }

    private static int centerAlpha(JComponent c) {
        var rendered = new BufferedImage(c.getWidth(), c.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var graphics = rendered.createGraphics();
        try { c.paint(graphics); } finally { graphics.dispose(); }
        return rendered.getRGB(c.getWidth() / 2, c.getHeight() / 2) >>> 24;
    }

    private static JRootPane glassRoot() {
        var root = new JRootPane();
        WorkbenchGlass.setTransparency(root, 44);
        root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
        return root;
    }
}
