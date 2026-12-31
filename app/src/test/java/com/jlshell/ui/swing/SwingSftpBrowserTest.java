package com.jlshell.ui.swing;

import com.jlshell.ui.support.UiThread;
import com.jlshell.core.session.SshSession;
import com.jlshell.sftp.model.*;
import com.jlshell.sftp.service.SftpService;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real Swing navigation with an isolated local directory and an in-memory remote fixture. */
@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class SwingSftpBrowserTest {
    @TempDir Path temporary;
    private static <T> T edt(Supplier<T> action) throws Exception {
        var result = new CompletableFuture<T>();
        SwingUtilities.invokeLater(() -> { try { result.complete(action.get()); } catch (Throwable error) { result.completeExceptionally(error); } });
        return result.get(10, TimeUnit.SECONDS);
    }
    private static Component named(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container parent) for (Component child : parent.getComponents()) { Component match = named(child, name); if (match != null) return match; }
        return null;
    }
    private static void await(Supplier<Boolean> condition) throws Exception {
        for (int i = 0; i < 150; i++) { if (edt(condition)) return; Thread.sleep(25); }
        fail("Timed out waiting for file browser");
    }
    private static void snapshot(RootPaneContainer window, String file) {
        try {
            JRootPane root = window.getRootPane();
            BufferedImage image = new BufferedImage(root.getWidth(), root.getHeight(), BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics(); root.printAll(graphics); graphics.dispose();
            Path output = Path.of("../ui/target/review/" + file); Files.createDirectories(output.getParent()); javax.imageio.ImageIO.write(image, "png", output.toFile());
        } catch (Exception error) { throw new RuntimeException(error); }
    }

    @Test void fileKindsFitBothPanesAcrossThemes() throws Exception {
        ConnectionSystem.prepareIcons();
        Path local = Files.createDirectory(temporary.resolve("workspace"));
        for (String name : List.of("Main.java", "app.tsx", "config.yaml", "Dockerfile", "logo.png", "main.go",
                "package.json", "README.md", "sample.py", "web.css", "index.html", "test.rs")) {
            Files.writeString(local.resolve(name), "fixture");
        }
        Files.createDirectory(local.resolve("src"));
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        var listing = new java.util.ArrayList<RemoteFileEntry>();
        listing.add(dir("/home/demo/logs", "logs"));
        for (String name : List.of("access.log", "archive.tar.gz", "backup.sql", "clip.mp4", "dashboard.vue",
                "demo.jpg", "deploy.sh", "landing.ts", "notes.pdf", "server.conf", "theme.css", "track.mp3")) {
            listing.add(file("/home/demo/" + name, name));
        }
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/home/demo", listing)));
        var browser = edt(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var view = new SwingSftpBrowser(session, service, new I18nService(Locale.SIMPLIFIED_CHINESE), ".", local);
            view.setBottomDocked(true);
            return view;
        });
        var owner = edt(() -> {
            var window = new JFrame("File kinds");
            window.add(browser.bottomToolbar(), BorderLayout.NORTH);
            window.add(browser);
            window.setSize(880, 436);
            window.setVisible(true);
            return window;
        });
        try {
            JTable left = edt(() -> (JTable) named(browser, "sftp.local.table"));
            JTable right = edt(() -> (JTable) named(browser, "sftp.remote.table"));
            await(() -> left.getRowCount() == 13 && right.getRowCount() == listing.size()
                    && Math.abs(left.getWidth() - right.getWidth()) < 18);
            for (var theme : List.of(AppTheme.DARK, AppTheme.LIGHT)) {
                edt(() -> {
                    SwingTheme.install(theme, "#3574f0", null, 13);
                    SwingTheme.update(owner);
                    owner.validate();
                    for (var table : List.of(left, right)) {
                        var pathHost = named(browser, table.getName().replace(".table", ".path")).getParent();
                        assertEquals(28, pathHost.getHeight());
                        for (var part : ((Container) pathHost.getComponent(0)).getComponents()) {
                            if (part.isShowing()) assertEquals(pathHost.getHeight(), 2 * part.getY() + part.getHeight());
                        }
                        var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
                        assertFalse(scroll.getHorizontalScrollBar().isShowing());
                        assertFalse(scroll.getViewport().isOpaque());
                        assertFalse(table.isOpaque());
                        assertFalse(table.getTableHeader().isOpaque());
                        assertTrue(scroll.getViewport().getViewRect().contains(table.getCellRect(0, table.getColumnCount() - 1, true)));
                        table.setRowSelectionInterval(3, 3);
                    }
                    var label = (JLabel) right.prepareRenderer(right.getCellRenderer(1, 0), 1, 0);
                    assertEquals(SftpFileIcon.LOG, label.getIcon());
                    assertEquals("/home/demo/access.log", label.getToolTipText());
                    var date = (JLabel) right.prepareRenderer(right.getCellRenderer(1, 2), 1, 2);
                    assertTrue(date.getToolTipText().startsWith("2026-"));
                    left.getRowSorter().toggleSortOrder(0);
                    var heading = (JLabel) left.getTableHeader().getDefaultRenderer()
                            .getTableCellRendererComponent(left, left.getColumnName(0), false, false, -1, 0);
                    assertNotNull(heading.getIcon());
                    snapshot(owner, "sftp-types-" + theme.name().toLowerCase(Locale.ROOT) + ".png");
                    return null;
                });
            }
            verify(service, times(1)).listDirectory(eq(session), anyString());
        } finally { edt(() -> { browser.close(); owner.dispose(); return null; }); }
    }

    @Test void narrowFileListsScrollIndependentlyAndPropertiesUseListingMetadata() throws Exception {
        Path localFile = Files.writeString(temporary.resolve("local.txt"), "content");
        boolean localHasPosixPermissions = Files.getFileStore(localFile).supportsFileAttributeView("posix");
        String name = "example-with-a-long-name-for-a-narrow-file-list.txt";
        String remotePath = "/fixture/" + name;
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/fixture", List.of(dir("/fixture/folder", "folder"), file(remotePath, name)))));
        var browser = edt(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            var result = new SwingSftpBrowser(session, service, new I18nService(Locale.SIMPLIFIED_CHINESE), ".", temporary);
            result.setBottomDocked(true);
            return result;
        });
        var frame = edt(() -> {
            var owner = new JFrame("File properties fixture");
            owner.add(browser.bottomToolbar(), BorderLayout.NORTH);
            owner.add(browser);
            owner.setSize(518, 385);
            owner.setVisible(true);
            return owner;
        });
        try {
            var localScroll = (JScrollPane) named(browser, "sftp.local.scroll");
            var remoteScroll = (JScrollPane) named(browser, "sftp.remote.scroll");
            var local = (JTable) localScroll.getViewport().getView();
            var remote = (JTable) remoteScroll.getViewport().getView();
            await(() -> remote.getRowCount() == 2 && local.getRowCount() == 1
                    && localScroll.getHorizontalScrollBar().isShowing() && remoteScroll.getHorizontalScrollBar().isShowing());
            edt(() -> {
                var label = (JLabel) remote.prepareRenderer(remote.getCellRenderer(1, 0), 1, 0);
                assertTrue(label.getText().endsWith(".txt"));
                assertTrue(label.getText().length() < name.length());
                assertEquals(remotePath, label.getToolTipText());
                var shift = java.awt.event.InputEvent.SHIFT_DOWN_MASK;
                remoteScroll.dispatchEvent(new java.awt.event.MouseWheelEvent(remoteScroll, java.awt.event.MouseEvent.MOUSE_WHEEL,
                        System.currentTimeMillis(), shift, 20, 20, 0, false, java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, 1));
                assertTrue(remoteScroll.getViewport().getViewPosition().x > 0, "Shift + wheel should scroll horizontally");
                remoteScroll.getHorizontalScrollBar().setValue(remoteScroll.getHorizontalScrollBar().getMaximum());
                var visible = remoteScroll.getViewport().getViewRect();
                assertTrue(visible.contains(remote.getCellRect(0, 3, true)), "The permissions column should be fully reachable");
                assertEquals(visible.x, remoteScroll.getColumnHeader().getViewPosition().x);
                assertEquals(0, localScroll.getViewport().getViewPosition().x);
                assertTrue(local.getColumnModel().getColumn(2).getWidth() > 0);
                snapshot(frame, "sftp-horizontal-scroll.png");

                remoteScroll.getHorizontalScrollBar().setValue(0);
                showContext(remote, 1);
                JList<?> popup = popupList();
                assertNotNull(popup);
                var action = java.util.stream.IntStream.range(0, popup.getModel().getSize())
                        .mapToObj(popup.getModel()::getElementAt)
                        .filter(com.jlshell.ui.swing.idea.IdeaListPopup.Row.class::isInstance)
                        .map(com.jlshell.ui.swing.idea.IdeaListPopup.Row.class::cast)
                        .filter(row -> row.title().equals("属性")).findFirst().orElseThrow();
                assertTrue(action.enabled());
                SwingUtilities.getWindowAncestor(popup).setVisible(false);
                action.action().run();
                var dialog = (JDialog) namedOwnedWindow(frame, "sftp.properties.dialog");
                assertTrue(dialog.isShowing());
                assertEquals(name, property(dialog, "name"));
                assertEquals(remotePath, property(dialog, "path"));
                var nameField = named(dialog, "sftp.properties.name");
                var pathField = named(dialog, "sftp.properties.path");
                assertTrue(SwingUtilities.convertPoint(nameField, 0, nameField.getHeight(), dialog).y
                        <= SwingUtilities.convertPoint(pathField, 0, 0, dialog).y);
                assertEquals("文件", property(dialog, "type"));
                assertTrue(property(dialog, "size").contains("24,576"));
                assertTrue(property(dialog, "modified").startsWith("2026-10-"));
                assertEquals("rw-r--r--", property(dialog, "permissions"));
                assertEquals("1000", property(dialog, "ownerId"));
                assertEquals("1000", property(dialog, "groupId"));
                snapshot(dialog, "sftp-file-properties.png");

                var key = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, java.awt.event.InputEvent.ALT_DOWN_MASK);
                local.setRowSelectionInterval(0, 0);
                local.getActionMap().get(local.getInputMap().get(key)).actionPerformed(null);
                assertFalse(dialog.isShowing());
                var localDialog = (JDialog) namedOwnedWindow(frame, "sftp.properties.dialog");
                assertEquals(localFile.toString(), property(localDialog, "path"));
                assertEquals("7 B", property(localDialog, "size"));
                assertNull(named(localDialog, "sftp.properties.ownerId"));
                if (localHasPosixPermissions) {
                    assertEquals(9, property(localDialog, "permissions").length());
                }
                frame.setSize(1240, 385);
                return null;
            });
            await(() -> !localScroll.getHorizontalScrollBar().isShowing() && !remoteScroll.getHorizontalScrollBar().isShowing());
            verify(service, times(1)).listDirectory(eq(session), anyString());
            verifyNoMoreInteractions(service);
        } finally { edt(() -> { browser.close(); frame.dispose(); return null; }); }
    }

    private static Window namedOwnedWindow(Window owner, String name) {
        return java.util.Arrays.stream(owner.getOwnedWindows())
                .filter(window -> window.isShowing() && name.equals(window.getName())).findFirst().orElseThrow();
    }

    private static String property(JDialog dialog, String key) {
        var field = (javax.swing.text.JTextComponent) named(dialog, "sftp.properties." + key);
        assertFalse(field.isEditable());
        return field.getText();
    }
    @Test void bottomDockShowsLocalAndRemoteSideBySideAndRetainsNavigation() throws Exception {
        Files.writeString(temporary.resolve("test.txt"), "content");
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/home/fixture", List.of(file("/home/fixture/test.txt", "test.txt")))));
        var browser = edt(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            return new SwingSftpBrowser(session, service, new I18nService(Locale.SIMPLIFIED_CHINESE), ".", temporary);
        });
        var toolbar = browser.bottomToolbar();
        var frame = edt(() -> {
            var f = new JFrame("Docked file layout");
            f.add(toolbar, BorderLayout.NORTH);
            f.add(browser);
            f.setSize(1000, 500);
            f.setVisible(true);
            return f;
        });
        try {
            JTable table = edt(() -> (JTable)named(browser,"sftp.remote.table"));
            await(() -> table.getRowCount() == 1);
            Component local = edt(() -> named(browser,"sftp.local")), remote = edt(() -> named(browser,"sftp.remote"));
            edt(() -> { table.setRowSelectionInterval(0,0); browser.setBottomDocked(true); frame.validate(); return null; });
            await(() -> {
                frame.validate();
                return named(toolbar, "sftp.upload").isShowing() && named(toolbar, "sftp.download").isShowing()
                        && Math.abs(local.getWidth() - remote.getWidth()) < 12;
            });
            edt(() -> {
                JSplitPane split = (JSplitPane)local.getParent();
                assertEquals(JSplitPane.HORIZONTAL_SPLIT, split.getOrientation());
                assertTrue(remote.getX() > local.getX()); assertEquals(local.getY(),remote.getY());
                var localTools = named(toolbar, "sftp.local.titleRow");
                var remoteTools = named(toolbar, "sftp.remote.titleRow");
                assertTrue(localTools.isShowing() && remoteTools.isShowing());
                assertTrue(remoteTools.getX() > localTools.getX());
                for (String name : List.of("sftp.local.home", "sftp.local.refresh", "sftp.remote.home",
                        "sftp.remote.refresh", "sftp.followTerminal")) {
                    assertTrue(named(toolbar, name).isShowing(), name);
                }
                assertNull(named(toolbar, "sftp.local.tree"));
                assertNull(named(toolbar, "sftp.remote.tree"));
                for (var pane : List.of(local, remote)) {
                    var tree = named(pane, pane.getName() + ".tree");
                    var pathHost = named(pane, pane.getName() + ".path").getParent();
                    assertTrue(tree.isShowing());
                    assertSame(pathHost.getParent(), tree.getParent());
                    assertTrue(tree.getX() + tree.getWidth() <= pathHost.getX());
                }
                var localTitle = (JLabel) named(localTools, "sftp.local.title");
                var remoteTitle = (JLabel) named(remoteTools, "sftp.remote.title");
                assertEquals(new WorkbenchIcon(WorkbenchIcon.Kind.COMPUTER), localTitle.getIcon());
                assertEquals(SwingConstants.LEFT, localTitle.getHorizontalTextPosition());
                assertEquals(SwingConstants.RIGHT, remoteTitle.getHorizontalTextPosition());
                var home = all(remote, JButton.class).stream().filter(button -> "/home".equals(button.getToolTipText()))
                        .findFirst().orElseThrow();
                var slash = all(home.getParent(), JLabel.class).stream().filter(Component::isShowing).findFirst().orElseThrow();
                assertEquals(slash.getPreferredSize().width, slash.getWidth());
                assertEquals(2, home.getMargin().right);
                assertNull(named(toolbar, "sftp.local.up"));
                assertNull(named(toolbar, "sftp.remote.up"));
                assertTrue(named(local, "sftp.local.up").isShowing());
                assertFalse(named(browser, "sftp.footer").isVisible());
                assertSame(table,named(browser,"sftp.remote.table")); assertEquals(0,table.getSelectedRow());
                assertTrue(toolbarFollowsDivider(toolbar, local, remote));
                snapshot(frame,"sftp-bottom-side-by-side.png");
                split.setDividerLocation(610);
                return null;
            });
            await(() -> {
                frame.validate();
                return local.getWidth() >= 610 && toolbarFollowsDivider(toolbar, local, remote);
            });
            edt(() -> {
                frame.setSize(510, 500);
                return null;
            });
            await(() -> !named(toolbar, "sftp.upload").isShowing() && !named(toolbar, "sftp.download").isShowing());
            edt(() -> {
                var buttons = all(remote, JButton.class);
                var edit = buttons.stream().filter(button -> "编辑路径".equals(button.getToolTipText())).findFirst().orElseThrow();
                assertTrue(edit.isShowing());
                var up = named(remote, "sftp.remote.up");
                assertTrue(up.isShowing(), "Parent directory must remain visible in a narrow pane");
                assertSame(edit.getParent(), up.getParent());
                assertTrue(up.getX() < edit.getX());
                edit.doClick();
                var path = (JTextField) named(remote, "sftp.remote.path");
                frame.validate();
                assertTrue(path.isShowing());
                assertTrue(path.getWidth() >= 80);
                assertEquals("/home/fixture", path.getText());
                var more = all(named(toolbar, "sftp.remote.titleRow"), JButton.class).stream()
                        .filter(button -> "文件操作".equals(button.getToolTipText())).findFirst().orElseThrow();
                more.doClick();
                JList<?> popup = popupList();
                assertNotNull(popup);
                var model = popup.getModel();
                var actions = java.util.stream.IntStream.range(0, model.getSize()).mapToObj(model::getElementAt)
                        .filter(com.jlshell.ui.swing.idea.IdeaListPopup.Row.class::isInstance)
                        .map(com.jlshell.ui.swing.idea.IdeaListPopup.Row.class::cast).toList();
                assertTrue(actions.stream().anyMatch(row -> row.title().equals("下载") && row.enabled()));
                assertTrue(actions.stream().anyMatch(row -> row.title().equals("下载到指定目录…") && row.enabled()));
                browser.setBottomDocked(false);
                frame.validate();
                return null;
            });
            edt(() -> {
                frame.validate();
                JSplitPane split=(JSplitPane)local.getParent();
                assertEquals(JSplitPane.VERTICAL_SPLIT,split.getOrientation());
                assertTrue(remote.getY()>local.getY());assertEquals(local.getX(),remote.getX());
                assertTrue(named(local, "sftp.local.titleRow").isVisible());
                assertTrue(named(remote, "sftp.remote.titleRow").isVisible());
                assertTrue(named(remote, "sftp.remote.tree").isShowing());
                assertTrue(named(browser, "sftp.footer").isVisible());
                assertEquals(0,table.getSelectedRow());return null;
            });
            verify(service,times(1)).listDirectory(eq(session),anyString());
        } finally { edt(() -> { browser.close();frame.dispose();return null; }); }
    }

    @Test void doubleClickSegmentsNavigateAndEmptyPathBarEditsTheCurrentPath() throws Exception {
        edt(() -> { SwingTheme.install(AppTheme.DARK, "#8b5cf6", null, 13); return null; });
        Path localDestination = Files.createDirectory(temporary.resolve("local destination"));
        Files.writeString(localDestination.resolve("local.txt"), "fixture");
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenAnswer(call -> {
            String path = call.getArgument(1);
            return CompletableFuture.completedFuture(new RemoteDirectoryListing(path,
                    path.equals("/home/fixture") ? List.of() : List.of(file(path + "/remote.txt", "remote.txt"))));
        });
        var browser = edt(() -> new SwingSftpBrowser(session, service,
                new I18nService(Locale.ENGLISH), "/home/fixture", temporary));
        var frame = edt(() -> {
            var owner = new JFrame();
            owner.add(browser.bottomToolbar(), BorderLayout.NORTH);
            owner.add(browser);
            browser.setBottomDocked(true);
            owner.setSize(1020, 450);
            owner.setVisible(true);
            return owner;
        });
        try {
            var remote = (JTextField) named(browser, "sftp.remote.path");
            var local = (JTextField) named(browser, "sftp.local.path");
            await(() -> "/home/fixture".equals(remote.getText()) && temporary.toString().equals(local.getText()));
            edt(() -> {
                JButton segment = all(remote.getParent(), JButton.class).stream()
                        .filter(button -> button.isShowing() && "/home".equals(button.getToolTipText()))
                        .findFirst().orElseThrow();
                postPathClicks(segment, 2);
                return null;
            });
            await(() -> "/home".equals(remote.getText()) && !remote.isShowing());
            edt(() -> {
                assertNull(popupTree());
                postPathClicks(remote.getParent().getComponent(0), 2);
                return null;
            });
            await(remote::isShowing);
            edt(() -> {
                assertEquals(28, remote.getHeight());
                assertEquals("/home", remote.getSelectedText());
                remote.setText("/another");
                remote.postActionEvent();
                return null;
            });
            await(() -> !remote.isShowing() && "/another".equals(remote.getText())
                    && ((JTable) named(browser, "sftp.remote.table")).getRowCount() == 1);
            edt(() -> {
                // The unused area to the right of the breadcrumb buttons also accepts double-clicks.
                var breadcrumbs = local.getParent().getComponent(0);
                postPathClicks(breadcrumbs, 2);
                return null;
            });
            await(local::isShowing);
            edt(() -> {
                assertEquals(temporary.toString(), local.getSelectedText());
                local.setText(localDestination.toString());
                local.postActionEvent();
                return null;
            });
            await(() -> !local.isShowing() && localDestination.toString().equals(local.getText())
                    && "local.txt".equals(((JTable) named(browser, "sftp.local.table")).getValueAt(0, 0)));
            edt(() -> {
                JButton parent = all(local.getParent(), JButton.class).stream()
                        .filter(button -> button.isShowing() && temporary.toString().equals(button.getToolTipText()))
                        .findFirst().orElseThrow();
                postPathClicks(parent, 2);
                return null;
            });
            await(() -> temporary.toString().equals(local.getText()) && !local.isShowing());
            edt(() -> {
                JButton segment = all(remote.getParent(), JButton.class).stream()
                        .filter(button -> button.isShowing() && "/another".equals(button.getToolTipText()))
                        .findFirst().orElseThrow();
                postPathClicks(segment, 1);
                return null;
            });
            await(() -> popupTree() != null);
            assertFalse(edt(remote::isShowing));
        } finally {
            edt(() -> { browser.close(); frame.dispose(); return null; });
        }
    }

    private static void postPathClicks(Component target, int count) {
        var queue = Toolkit.getDefaultToolkit().getSystemEventQueue();
        var when = System.currentTimeMillis();
        int x = target instanceof JButton ? target.getWidth() / 2 : target.getWidth() - 8;
        int y = target.getHeight() / 2;
        for (int click = 1; click <= count; click++) {
            queue.postEvent(new java.awt.event.MouseEvent(target, java.awt.event.MouseEvent.MOUSE_PRESSED,
                    when, java.awt.event.InputEvent.BUTTON1_DOWN_MASK, x, y, click, false, java.awt.event.MouseEvent.BUTTON1));
            queue.postEvent(new java.awt.event.MouseEvent(target, java.awt.event.MouseEvent.MOUSE_RELEASED,
                    when, 0, x, y, click, false, java.awt.event.MouseEvent.BUTTON1));
            queue.postEvent(new java.awt.event.MouseEvent(target, java.awt.event.MouseEvent.MOUSE_CLICKED,
                    when, 0, x, y, click, false, java.awt.event.MouseEvent.BUTTON1));
        }
    }

    private static boolean toolbarFollowsDivider(JComponent toolbar, Component local, Component remote) {
        var localTools = named(toolbar, "sftp.local.titleRow");
        var remoteTools = named(toolbar, "sftp.remote.titleRow");
        int leftEdge = SwingUtilities.convertPoint(local, local.getWidth(), 0, toolbar).x;
        int rightEdge = SwingUtilities.convertPoint(remote, 0, 0, toolbar).x;
        int leftGap = leftEdge - localTools.getX() - localTools.getWidth();
        int rightGap = remoteTools.getX() - rightEdge;
        return leftGap >= 0 && rightGap >= 0 && Math.abs(leftGap - rightGap) <= 1;
    }

    @Test void previewUsesHostChromeAndRefreshesOpenControls() throws Exception {
        var session = mock(SshSession.class);
        var id = com.jlshell.core.model.SessionId.randomId();
        when(session.sessionId()).thenReturn(id);
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/fixture", List.of())));
        var host = new com.jlshell.plugin.loader.ScopedHostExtensions(id.toString(), "preview-fixture");
        try (var registered = host.registerPreview(new com.jlshell.plugin.api.host.HostExtensions.PreviewProvider(
                "fixture", "Fixture", file -> true, file -> {
                    var form = new JPanel();
                    var encoding = new JComboBox<>(new String[]{"UTF-8", "GB18030"});
                    encoding.setName("preview.encoding");
                    form.add(new JButton("保存…"));
                    form.add(encoding);
                    return CompletableFuture.completedFuture(form);
                }))) {
            var frame = edt(() -> {
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
                var browser = new SwingSftpBrowser(session, service, new I18nService(Locale.SIMPLIFIED_CHINESE), ".", temporary);
                var owner = new JFrame("Preview fixture");
                owner.setContentPane(browser);
                owner.setSize(600, 500);
                owner.setVisible(true);
                return owner;
            });
            try {
                var file = new com.jlshell.plugin.api.host.HostExtensions.FileRef(
                        id.toString(), "/fixture/example.json", "example.json", false, 10);
                host.openPreview(file).get(10, TimeUnit.SECONDS);
                edt(() -> {
                    var dialog = (JDialog) frame.getOwnedWindows()[0];
                    var title = (JLabel) named(dialog, "dialog.title");
                    assertEquals("example.json", title.getText());
                    assertTrue(title.isShowing());
                    var encoding = (JComboBox<?>) named(dialog, "preview.encoding");
                    assertInstanceOf(com.jlshell.ui.swing.idea.IdeaComboBoxUI.class, encoding.getUI());
                    encoding.showPopup();
                    assertTrue(java.util.Arrays.stream(dialog.getOwnedWindows())
                            .anyMatch(window -> "settings.comboWindow".equals(window.getName()) && window.isShowing()));
                    encoding.hidePopup();
                    SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
                    SwingDialogChrome.refreshPreviews();
                    assertTrue(dialog.isShowing());
                    assertInstanceOf(com.jlshell.ui.swing.idea.IdeaComboBoxUI.class, encoding.getUI());
                    assertEquals(UIManager.getColor("Panel.background"), encoding.getParent().getBackground());
                    return null;
                });
            } finally {
                edt(() -> { ((SwingSftpBrowser) frame.getContentPane()).close(); frame.dispose(); return null; });
            }
        } finally { host.close(); }
    }

    @Test void fileMenusCalculateLocalAndRemoteMd5AndRejectFolders() throws Exception {
        Files.writeString(temporary.resolve("abc.txt"), "abc");
        Files.createDirectory(temporary.resolve("folder"));
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/fixture", List.of(dir("/fixture/folder", "folder"), file("/fixture/abc.txt", "abc.txt")))));
        when(service.md5(eq(session), eq("/fixture/abc.txt"), any()))
                .thenReturn(CompletableFuture.completedFuture("900150983cd24fb0d6963f7d28e17f72"));
        var browser = edt(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            return new SwingSftpBrowser(session, service, new I18nService(Locale.SIMPLIFIED_CHINESE), ".", temporary);
        });
        var frame = edt(() -> { var f = new JFrame("MD5 menus"); f.setContentPane(browser); f.setSize(650, 760); f.setVisible(true); return f; });
        try {
            for (String side : List.of("local", "remote")) {
                var table = (JTable) edt(() -> named(browser, "sftp." + side + ".table"));
                await(() -> table.getRowCount() == 2);
                edt(() -> {
                    table.setRowSelectionInterval(0, 0);
                    showContext(table, 0);
                    assertFalse(md5Row().enabled(), "A directory cannot be hashed from the file menu");
                    SwingUtilities.getWindowAncestor(popupList()).setVisible(false);
                    table.setRowSelectionInterval(1, 1);
                    showContext(table, 1);
                    var row = md5Row(); assertTrue(row.enabled());
                    SwingUtilities.getWindowAncestor(popupList()).setVisible(false);
                    row.action().run();
                    return null;
                });
                await(() -> {
                    for (Window window : frame.getOwnedWindows()) if (window.isShowing() && "sftp.md5.dialog".equals(window.getName())) {
                        var results = (JTable) named(window, "sftp.md5.results");
                        if ("900150983cd24fb0d6963f7d28e17f72".equals(results.getValueAt(0, 1))) return true;
                    }
                    return false;
                });
                edt(() -> { for (Window window : frame.getOwnedWindows()) if ("sftp.md5.dialog".equals(window.getName())) window.dispose(); return null; });
            }
            verify(service).md5(eq(session), eq("/fixture/abc.txt"), any());
            edt(() -> { assertTrue(frame.isShowing()); assertEquals(0, frame.getExtendedState() & JFrame.ICONIFIED); return null; });
        } finally { edt(() -> { browser.close(); frame.dispose(); return null; }); }
    }

    private static void showContext(JTable table, int row) {
        Rectangle cell = table.getCellRect(row, 0, true);
        table.dispatchEvent(new java.awt.event.MouseEvent(table, java.awt.event.MouseEvent.MOUSE_RELEASED,
                System.currentTimeMillis(), 0, cell.x + 30, cell.y + 10, 1, true, java.awt.event.MouseEvent.BUTTON3));
    }

    private static com.jlshell.ui.swing.idea.IdeaListPopup.Row md5Row() {
        JList<?> popup = popupList(); assertNotNull(popup);
        for (int index = 0; index < popup.getModel().getSize(); index++) {
            Object value = popup.getModel().getElementAt(index);
            if (value instanceof com.jlshell.ui.swing.idea.IdeaListPopup.Row row && row.title().contains("MD5")) return row;
        }
        throw new AssertionError("MD5 menu action missing");
    }

    @Test void followsCurrentTerminalOnOpenAndDirectoryChangesAndCanBePaused() throws Exception {
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId()); var service = mock(SftpService.class);
        var slow = new CompletableFuture<RemoteDirectoryListing>();
        when(service.listDirectory(eq(session), anyString())).thenAnswer(call -> {
            String target = call.getArgument(1);
            if ("/slow".equals(target)) return slow;
            return CompletableFuture.completedFuture(new RemoteDirectoryListing(target, List.of()));
        });
        var cwd = new com.jlshell.core.support.MutableValue<>("/terminal/initial");
        Supplier<SwingSftpBrowser> factory = com.jlshell.ui.support.UiThread.supplyAsync(() ->
                SwingSftpBrowser.prepare(session, service, new I18nService(Locale.SIMPLIFIED_CHINESE), "/configured", cwd))
                .get(10, TimeUnit.SECONDS);
        SwingSftpBrowser browser = edt(() -> { SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13); return factory.get(); });
        try {
            JTextField path = (JTextField) edt(() -> named(browser, "sftp.remote.path"));
            JToggleButton follow = (JToggleButton) edt(() -> named(browser, "sftp.followTerminal"));
            await(() -> path.getText().equals("/terminal/initial"));
            assertTrue(edt(follow::isSelected));
            com.jlshell.ui.support.UiThread.run(() -> cwd.set("/slow"));
            await(() -> mockingDetails(service).getInvocations().stream().anyMatch(i -> i.getMethod().getName().equals("listDirectory") && "/slow".equals(i.getArgument(1))));
            // Return to the displayed directory while the previous request is still pending.
            com.jlshell.ui.support.UiThread.run(() -> cwd.set("/terminal/initial"));
            await(() -> mockingDetails(service).getInvocations().stream().filter(i -> i.getMethod().getName().equals("listDirectory") && "/terminal/initial".equals(i.getArgument(1))).count() >= 2);
            slow.complete(new RemoteDirectoryListing("/slow", List.of()));
            edt(() -> { follow.doClick(); return null; });
            com.jlshell.ui.support.UiThread.supplyAsync(() -> { cwd.set("/中文 path%+"); return null; }).get(10, TimeUnit.SECONDS);
            edt(() -> { assertEquals("/terminal/initial", path.getText()); follow.doClick(); return null; });
            await(() -> path.getText().equals("/中文 path%+"));
            edt(() -> { browser.close(); return null; });
            com.jlshell.ui.support.UiThread.supplyAsync(() -> { cwd.set("/after-close"); return null; }).get(10, TimeUnit.SECONDS);
            edt(() -> null);
            verify(service, never()).listDirectory(session, "/after-close");
        } finally { edt(() -> { browser.close(); return null; }); }
    }

    @Test void dropsFilesBothWaysAcrossTheFilePanes() throws Exception {
        Path source = Files.writeString(temporary.resolve("local.txt"), "local");
        var session = mock(SshSession.class);
        var service = mock(SftpService.class);
        var uploaded = new CompletableFuture<TransferRequest>();
        var downloaded = new CompletableFuture<TransferRequest>();
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/remote", List.of(file("/remote/remote.txt", "remote.txt")))));
        when(service.upload(eq(session), any(), any())).thenAnswer(call -> {
            uploaded.complete(call.getArgument(1));
            return CompletableFuture.completedFuture(null);
        });
        when(service.download(eq(session), any(), any())).thenAnswer(call -> {
            downloaded.complete(call.getArgument(1));
            return CompletableFuture.completedFuture(null);
        });
        var browser = edt(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            return new SwingSftpBrowser(session, service, new I18nService(Locale.ENGLISH), "/remote", temporary);
        });
        var frame = edt(() -> {
            JFrame window = new JFrame("JLShell file drop test");
            window.add(browser);
            window.setSize(650, 540);
            window.setVisible(true);
            return window;
        });
        try {
            var local = (JTable) named(browser, "sftp.local.table");
            var remote = (JTable) named(browser, "sftp.remote.table");
            await(() -> local.getRowCount() == 1 && remote.getRowCount() == 1);
            localFileExport(local, source);
            edt(() -> {
                assertTrue(dropSelected(local, remote));
                return null;
            });
            await(() -> transferConfirmationIsShowing(frame));
            edt(() -> {
                var dialog = namedOwnedWindow(frame, "sftp.dropConfirmation");
                ((JCheckBox) named(dialog, "sftp.skipDropConfirmation")).setSelected(true);
                ((JButton) named(dialog, "dialog.ok")).doClick();
                return null;
            });
            assertEquals(source, uploaded.get(5, TimeUnit.SECONDS).localPath());
            await(() -> browser.activeTransferDescription() == null);
            edt(() -> {
                assertTrue(dropSelected(remote, local));
                return null;
            });
            assertEquals(temporary.resolve("remote.txt"), downloaded.get(5, TimeUnit.SECONDS).localPath());
        } finally {
            edt(() -> { browser.close(); frame.dispose(); return null; });
        }
    }

    private static void localFileExport(JTable table, Path path) throws Exception {
        var files = new java.awt.datatransfer.Clipboard("JLShell export test");
        edt(() -> {
            table.setRowSelectionInterval(0, 0);
            table.getTransferHandler().exportToClipboard(table, files, TransferHandler.COPY);
            return null;
        });
        assertEquals(List.of(path.toFile()), files.getData(java.awt.datatransfer.DataFlavor.javaFileListFlavor));
    }

    @Test void downloadsToChosenDirectoryAndRetainsActualLocationAfterClosingTheBrowser() throws Exception {
        Path destination = Files.createTempDirectory(temporary, "destination");
        Path expected = destination.resolve("sample.txt");
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/remote", List.of(file("/remote/sample.txt", "sample.txt")))));
        var request = new CompletableFuture<TransferRequest>();
        var finish = new CompletableFuture<Void>();
        when(service.download(eq(session), any(), any())).thenAnswer(call -> {
            request.complete(call.getArgument(1));
            return finish;
        });
        var browser = edt(() -> new SwingSftpBrowser(session, service, new I18nService(Locale.ENGLISH), "/remote", temporary));
        var status = edt(() -> new SwingStatusBar(new I18nService(Locale.ENGLISH)::get,
                new com.jlshell.core.support.RecentApplicationLogs()));
        var frame = edt(() -> {
            var owner = new JFrame();
            owner.add(browser);
            owner.add(status, BorderLayout.SOUTH);
            owner.setSize(600, 550);
            owner.setVisible(true);
            return owner;
        });
        try {
            var remote = (JTable) named(browser, "sftp.remote.table");
            await(() -> remote.getRowCount() == 1);
            CompletableFuture<Void> choose = new CompletableFuture<>();
            SwingUtilities.invokeLater(() -> {
                try {
                    showContext(remote, 0);
                    var action = menuAction("Download to folder…");
                    SwingUtilities.getWindowAncestor(popupList()).dispose();
                    action.action().run();
                    choose.complete(null);
                } catch (Throwable error) {
                    choose.completeExceptionally(error);
                }
            });
            await(() -> all(frame, JFileChooser.class).stream().anyMatch(Component::isShowing)
                    || java.util.Arrays.stream(Window.getWindows()).filter(Window::isShowing)
                            .anyMatch(window -> !all(window, JFileChooser.class).isEmpty()));
            edt(() -> {
                var chooser = java.util.Arrays.stream(Window.getWindows()).filter(Window::isShowing)
                        .flatMap(window -> all(window, JFileChooser.class).stream()).findFirst().orElseThrow();
                assertEquals(JFileChooser.DIRECTORIES_ONLY, chooser.getFileSelectionMode());
                chooser.setSelectedFile(destination.toFile());
                chooser.approveSelection();
                return null;
            });
            choose.get(5, TimeUnit.SECONDS);
            assertEquals(expected, request.get(5, TimeUnit.SECONDS).localPath());
            assertEquals(new SftpDownloadLocation(expected, false), edt(browser::activeDownload));
            edt(() -> {
                ((JButton) named(browser, "sftp.transferProgress")).doClick();
                var popup = namedOwnedWindow(frame, "idea.componentPopupWindow");
                var details = (JTable) named(popup, "sftp.transferDetails");
                showContext(details, 0);
                assertOpenFolderMenu();
                return null;
            });
            Files.writeString(expected, "fixture");
            finish.complete(null);
            await(() -> SftpDownloadHistory.recent().stream().anyMatch(download -> download.path().equals(expected)));
            edt(() -> {
                browser.close();
                assertTrue(SftpDownloadHistory.recent().stream().anyMatch(download -> download.path().equals(expected)));
                status.refresh();
                var historyButton = (JButton) named(status, "status.transfers");
                assertTrue(historyButton.isVisible());
                historyButton.doClick();
                var history = (JList<?>) named(namedOwnedWindow(frame, "idea.contentPopup"), "status.transferList");
                var entry = (SwingStatusBar.TransferItem) history.getModel().getElementAt(0);
                assertEquals(new SftpDownloadLocation(expected, true), entry.location());
                Rectangle cell = history.getCellBounds(0, 0);
                history.dispatchEvent(new java.awt.event.MouseEvent(history, java.awt.event.MouseEvent.MOUSE_RELEASED,
                        System.currentTimeMillis(), 0, cell.x + 10, cell.y + 5, 1, true, java.awt.event.MouseEvent.BUTTON3));
                assertOpenFolderMenu();
                return null;
            });
        } finally {
            edt(() -> {
                java.util.Arrays.stream(Window.getWindows()).flatMap(window -> all(window, JFileChooser.class).stream())
                        .filter(Component::isShowing).forEach(JFileChooser::cancelSelection);
                status.close();
                browser.close();
                frame.dispose();
                return null;
            });
        }
    }

    private static void assertOpenFolderMenu() {
        var manager = MenuSelectionManager.defaultManager();
        var menu = (JPopupMenu) manager.getSelectedPath()[0];
        assertEquals("Open containing folder", ((JMenuItem) menu.getComponent(0)).getText());
        menu.setVisible(false);
    }

    @Test void cancelsPendingDirectoryScanWithoutWaitingForTheServer() throws Exception {
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        var started = new CompletableFuture<Void>();
        var slow = new CompletableFuture<RemoteDirectoryListing>();
        when(service.listDirectory(session, "/remote")).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/remote", List.of(dir("/remote/src", "src")))));
        when(service.listDirectory(session, "/remote/src")).thenAnswer(call -> {
            started.complete(null);
            return slow;
        });
        var browser = edt(() -> new SwingSftpBrowser(session, service, new I18nService(Locale.ENGLISH), "/remote", temporary));
        try {
            var remote = (JTable) named(browser, "sftp.remote.table");
            var download = (JButton) named(browser, "sftp.download");
            await(() -> remote.getRowCount() == 1);
            edt(() -> { remote.setRowSelectionInterval(0, 0); download.doClick(); return null; });
            started.get(5, TimeUnit.SECONDS);
            edt(() -> { ((JButton) named(browser, "sftp.cancel")).doClick(); return null; });
            await(() -> download.isEnabled() && "Transfer cancelled".equals(((JLabel) named(browser, "sftp.status")).getText()));
            assertFalse(Files.exists(temporary.resolve("src")));
            verify(service, never()).download(any(), any(), any());
        } finally {
            slow.complete(new RemoteDirectoryListing("/remote/src", List.of()));
            edt(() -> { browser.close(); return null; });
        }
    }

    @Test void downloadsFolderFromToolbarAndPromptsBeforeReplacingNestedFileOnDrop() throws Exception {
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenAnswer(call -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            String path = call.getArgument(1);
            return CompletableFuture.completedFuture(new RemoteDirectoryListing(path, switch (path) {
                case "/remote" -> List.of(dir("/remote/src", "src"), file("/remote/notes.txt", "notes.txt"));
                case "/remote/src" -> List.of(dir("/remote/src/empty","empty"), file("/remote/src/main.py", "main.py"));
                case "/remote/src/empty" -> List.of();
                default -> fail(path);
            }));
        });
        when(service.download(eq(session), any(), any())).thenAnswer(call -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            TransferRequest request = call.getArgument(1);
            Files.writeString(request.localPath(), request.remotePath());
            return CompletableFuture.completedFuture(null);
        });
        var browser = edt(() -> new SwingSftpBrowser(session, service, new I18nService(Locale.ENGLISH), "/remote", temporary));
        var frame = edt(() -> {
            var owner = new JFrame();
            owner.add(browser);
            owner.setSize(820, 550);
            owner.setVisible(true);
            return owner;
        });
        try {
            var remote = (JTable) named(browser, "sftp.remote.table");
            var local = (JTable) named(browser, "sftp.local.table");
            await(() -> remote.getRowCount() == 2);
            edt(() -> {
                remote.setRowSelectionInterval(0, 0);
                assertTrue(named(browser, "sftp.download").isEnabled());
                showContext(remote, 0);
                for (String title : List.of("Download", "Download to folder…", "Prepare drag to file manager"))
                    assertTrue(menuAction(title).enabled());
                SwingUtilities.getWindowAncestor(popupList()).dispose();
                remote.setRowSelectionInterval(0, 1);
                ((JButton) named(browser, "sftp.download")).doClick();
                return null;
            });
            await(() -> local.getRowCount() == 2 && browser.activeTransferDescription() == null);
            assertTrue(Files.isDirectory(temporary.resolve("src/empty")));
            Path localFile = temporary.resolve("src/main.py");
            assertEquals("/remote/src/main.py", Files.readString(localFile));
            assertEquals("/remote/notes.txt", Files.readString(temporary.resolve("notes.txt")));
            Files.writeString(localFile, "local changes");
            assertTrue(edt(() -> dropSelected(remote, local)));
            await(() -> transferConfirmationIsShowing(frame));
            edt(() -> {
                var dialog = namedOwnedWindow(frame, "sftp.dropConfirmation");
                ((JButton) named(dialog, "dialog.cancel")).doClick();
                return null;
            });
            await(() -> !transferConfirmationIsShowing(frame));
            assertEquals("local changes", Files.readString(localFile));
            verify(service, times(2)).download(eq(session), any(), any());
        } finally { edt(() -> { browser.close(); frame.dispose(); return null; }); }
    }

    @Test void preparesMultipleRemoteFilesAsNativeDragFiles() throws Exception {
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        when(service.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/remote", List.of(file("/remote/a b.txt", "a b.txt"), file("/remote/中文.txt", "中文.txt"),
                        dir("/remote/folder", "folder")))));
        when(service.listDirectory(session, "/remote/folder")).thenReturn(CompletableFuture.completedFuture(
                new RemoteDirectoryListing("/remote/folder", List.of(file("/remote/folder/nested.txt", "nested.txt")))));
        when(service.download(eq(session), any(), any())).thenAnswer(call -> {
            TransferRequest request = call.getArgument(1);
            Files.writeString(request.localPath(), request.remotePath());
            return CompletableFuture.completedFuture(null);
        });
        var browser = edt(() -> new SwingSftpBrowser(session, service, new I18nService(Locale.ENGLISH), "/remote", temporary));
        var frame = edt(() -> {
            var owner = new JFrame();
            owner.add(browser);
            owner.setSize(600, 550);
            owner.setVisible(true);
            return owner;
        });
        try {
            var remote = (JTable) named(browser, "sftp.remote.table");
            await(() -> remote.getRowCount() == 3);
            var clipboard = new java.awt.datatransfer.Clipboard("JLShell native drag payload");
            var fileList = java.awt.datatransfer.DataFlavor.javaFileListFlavor;
            edt(() -> {
                remote.setRowSelectionInterval(0, 2);
                showContext(remote, 0);
                var prepare = menuAction("Prepare drag to file manager");
                assertTrue(prepare.enabled());
                SwingUtilities.getWindowAncestor(popupList()).dispose();
                prepare.action().run();
                return null;
            });
            await(() -> {
                remote.getTransferHandler().exportToClipboard(remote, clipboard, TransferHandler.COPY);
                return clipboard.isDataFlavorAvailable(fileList);
            });
            @SuppressWarnings("unchecked")
            var exported = (List<java.io.File>) clipboard.getData(fileList);
            assertEquals(3, exported.size());
            for (var file : exported) {
                if (file.isDirectory()) assertEquals("/remote/folder/nested.txt", Files.readString(file.toPath().resolve("nested.txt")));
                else assertEquals("/remote/" + file.getName(), Files.readString(file.toPath()));
            }
            var uriList = new java.awt.datatransfer.DataFlavor("text/uri-list;class=java.lang.String");
            assertTrue(clipboard.getData(uriList).toString().contains("a%20b.txt"));
        } finally { edt(() -> { browser.close(); frame.dispose(); return null; }); }
    }

    private static com.jlshell.ui.swing.idea.IdeaListPopup.Row menuAction(String title) {
        var popup = popupList();
        var model = popup.getModel();
        return java.util.stream.IntStream.range(0, model.getSize()).mapToObj(model::getElementAt)
                .filter(com.jlshell.ui.swing.idea.IdeaListPopup.Row.class::isInstance)
                .map(com.jlshell.ui.swing.idea.IdeaListPopup.Row.class::cast)
                .filter(row -> title.equals(row.title())).findFirst().orElseThrow();
    }

    private static boolean dropSelected(JTable source, JTable destination) {
        source.setRowSelectionInterval(0, 0);
        var clipboard = new java.awt.datatransfer.Clipboard("JLShell test");
        source.getTransferHandler().exportToClipboard(source, clipboard, TransferHandler.COPY);
        return ((SwingSftpBrowser.FileTransfer) destination.getTransferHandler())
                .drop(clipboard.getContents(null), null);
    }

    private static boolean transferConfirmationIsShowing(Window owner) {
        return java.util.Arrays.stream(owner.getOwnedWindows())
                .anyMatch(window -> window.isShowing() && "sftp.dropConfirmation".equals(window.getName()));
    }

    @Test void confirmsTerminalBatchAndStillConfirmsOverwritesAfterOptOut() throws Exception {
        Path first = Files.writeString(temporary.resolve("first.txt"), "abc");
        Path second = Files.writeString(temporary.resolve("second.txt"), "defgh");
        var i18n = new I18nService(Locale.ENGLISH);
        var session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        var service = mock(SftpService.class);
        var settings = mock(com.jlshell.core.service.AppSettingsService.class);
        when(settings.get(anyString(), anyString())).thenReturn("false");
        var collision = new java.util.concurrent.atomic.AtomicBoolean();
        when(service.listDirectory(eq(session), anyString())).thenAnswer(call -> {
            String directory = call.getArgument(1);
            return CompletableFuture.completedFuture(new RemoteDirectoryListing(directory,
                    collision.get() ? List.of(file(directory + "/first.txt", "first.txt")) : List.of()));
        });
        var started = new LinkedBlockingQueue<TransferRequest>();
        var finishFirst = new CompletableFuture<Void>();
        when(service.upload(eq(session), any(), any())).thenAnswer(call -> {
            TransferRequest request = call.getArgument(1);
            started.add(request);
            return first.equals(request.localPath()) ? finishFirst : CompletableFuture.completedFuture(null);
        });
        var browser = edt(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            return SwingSftpBrowser.prepare(session, service, i18n, "/default",
                    com.jlshell.plugin.api.ui.ObservableValue.constant(""), settings).get();
        });
        var frame = edt(() -> {
            JFrame window = new JFrame("JLShell transfer test");
            window.add(browser);
            window.setSize(650, 500);
            window.setVisible(true);
            return window;
        });
        java.awt.datatransfer.Transferable drop = new java.awt.datatransfer.Transferable() {
            private final java.awt.datatransfer.DataFlavor flavor = java.awt.datatransfer.DataFlavor.javaFileListFlavor;
            public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() { return new java.awt.datatransfer.DataFlavor[]{flavor}; }
            public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor candidate) { return flavor.equals(candidate); }
            public Object getTransferData(java.awt.datatransfer.DataFlavor candidate) { return List.of(first.toFile(), second.toFile()); }
        };
        try {
            assertTrue(edt(() -> browser.uploadFromTerminal(drop, "/terminal/cwd", () -> {})));
            await(() -> transferConfirmationIsShowing(frame));
            edt(() -> {
                var dialog = namedOwnedWindow(frame, "sftp.dropConfirmation");
                assertEquals("/terminal/cwd", ((JTextField) named(dialog, "sftp.dropDestination")).getText());
                assertTrue(started.isEmpty());
                ((JCheckBox) named(dialog, "sftp.skipDropConfirmation")).setSelected(true);
                ((JButton) named(dialog, "dialog.ok")).doClick();
                return null;
            });
            assertEquals("/terminal/cwd/first.txt", started.poll(5, TimeUnit.SECONDS).remotePath());
            assertTrue(started.isEmpty());
            finishFirst.complete(null);
            assertEquals("/terminal/cwd/second.txt", started.poll(5, TimeUnit.SECONDS).remotePath());
            await(() -> browser.activeTransferDescription() == null);
            edt(() -> {
                var progress = (SftpTransferProgress) named(browser, "sftp.transferProgress");
                assertEquals(1.0, progress.fraction());
                progress.doClick();
                return null;
            });
            await(() -> java.util.Arrays.stream(frame.getOwnedWindows())
                    .anyMatch(window -> window.isShowing() && "idea.componentPopupWindow".equals(window.getName())));
            edt(() -> {
                var popup = namedOwnedWindow(frame, "idea.componentPopupWindow");
                var table = (JTable) named(popup, "sftp.transferDetails");
                assertEquals("first.txt", table.getValueAt(0, 0));
                assertEquals("Completed", table.getValueAt(1, 2));
                return null;
            });
            assertTrue(edt(() -> browser.uploadFromTerminal(drop, "", () -> {})));
            assertEquals("/default/first.txt", started.poll(5, TimeUnit.SECONDS).remotePath());
            assertEquals("/default/second.txt", started.poll(5, TimeUnit.SECONDS).remotePath());
            await(() -> browser.activeTransferDescription() == null);
            verify(settings).set("sftp.skipDropConfirmation", "true");

            collision.set(true);
            assertTrue(edt(() -> browser.uploadFromTerminal(drop, "/terminal/cwd", () -> {})));
            await(() -> transferConfirmationIsShowing(frame));
            edt(() -> {
                var dialog = namedOwnedWindow(frame, "sftp.dropConfirmation");
                assertNull(named(dialog, "sftp.skipDropConfirmation"));
                ((JButton) named(dialog, "dialog.cancel")).doClick();
                return null;
            });
            assertTrue(started.isEmpty());
        } finally {
            edt(() -> { browser.close(); frame.dispose(); return null; });
        }
    }

    @Test void browsesWithPopupTreeBreadcrumbsTransfersAndThemeChanges() throws Exception {
        Files.createDirectory(temporary.resolve("Documents"));
        Files.createDirectory(temporary.resolve("Projects"));
        Files.writeString(temporary.resolve("README.md"), "local fixture");
        SshSession session = mock(SshSession.class);
        when(session.sessionId()).thenReturn(com.jlshell.core.model.SessionId.randomId());
        SftpService service = mock(SftpService.class);
        CompletableFuture<RemoteDirectoryListing> slow = new CompletableFuture<>();
        when(service.listDirectory(eq(session), anyString())).thenAnswer(call -> {
            String path = call.getArgument(1);
            if (path.equals("/slow")) return slow;
            String canonical = path.equals(".") ? "/home/fixture" : path;
            List<RemoteFileEntry> rows = canonical.equals("/") ? List.of(dir("/home", "home"))
                    : canonical.equals("/home") ? List.of(dir("/home/fixture", "fixture"))
                    : canonical.endsWith("Documents") ? List.of(file(canonical + "/notes.txt", "notes.txt"))
                    : List.of(dir(canonical + "/Documents", "Documents"), dir(canonical + "/Projects", "Projects"), file(canonical + "/server.log", "server.log"), file(canonical + "/config.yaml", "config.yaml"));
            return CompletableFuture.completedFuture(new RemoteDirectoryListing(canonical, rows));
        });
        when(service.upload(eq(session), any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(service.download(eq(session), any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        SwingSftpBrowser browser = edt(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            return new SwingSftpBrowser(session, service, new I18nService(Locale.SIMPLIFIED_CHINESE), ".", temporary);
        });
        JFrame frame = edt(() -> { JFrame f = new JFrame("JLShell · 文件"); f.setContentPane(browser); f.setSize(650, 760); f.setLocation(80, 60); f.setVisible(true); return f; });
        try {
            JTable remote = (JTable) edt(() -> named(browser, "sftp.remote.table"));
            JTable local = (JTable) edt(() -> named(browser, "sftp.local.table"));
            JTextField path = (JTextField) edt(() -> named(browser, "sftp.remote.path"));
            await(() -> remote.getRowCount() == 4 && local.getRowCount() == 3);
            edt(() -> {
                assertTrue(named(browser, "sftp.remote").getY() > named(browser, "sftp.local").getY());
                assertTrue(all(browser, JTree.class).isEmpty(), "Directory trees must not occupy the main layout");
                assertTrue(all(browser, java.awt.Component.class).stream().noneMatch(component -> component.getClass().getName().startsWith("javafx.")));
                snapshot(frame, "sftp-dark.png");
                ((JButton) named(browser, "sftp.remote.tree")).doClick(); return null;
            });
            await(() -> popupTree() != null && popupTree().getSelectionPath() != null);
            edt(() -> {
                JTree tree = popupTree(); assertEquals("fixture", tree.getSelectionPath().getLastPathComponent().toString());
                assertTrue(tree.getRowCount() >= 4);
                return null;
            });
            // Capture the actual popup as well as the frame for visual review.
            edt(() -> {
                try { var area = new Rectangle(frame.getLocationOnScreen(), frame.getSize()); javax.imageio.ImageIO.write(new Robot().createScreenCapture(area), "png", Path.of("../ui/target/review/sftp-tree-dark.png").toFile()); }
                catch (Exception error) { throw new RuntimeException(error); }
                return null;
            });
            clickTreeNode("Documents");
            await(() -> remote.getRowCount() == 1 && path.getText().equals("/home/fixture/Documents"));
            await(() -> popupTree() == null);
            // Upload uses the currently displayed remote directory, not the original start path.
            edt(() -> {
                for (int row = 0; row < local.getRowCount(); row++) if ("README.md".equals(local.getValueAt(row, 0))) local.setRowSelectionInterval(row, row);
                ((JButton) named(browser, "sftp.upload")).doClick(); return null;
            });
            await(() -> mockingDetails(service).getInvocations().stream().anyMatch(i -> i.getMethod().getName().equals("upload")));
            verify(service).upload(eq(session), argThat(r -> r.localPath().equals(temporary.resolve("README.md")) && r.remotePath().equals("/home/fixture/Documents/README.md")), any());
            // Clicking a breadcrumb opens its tree; clicking the root selects that ancestor.
            edt(() -> { all(named(browser, "sftp.remote"), JButton.class).stream().filter(b -> "/home/fixture".equals(b.getToolTipText())).findFirst().orElseThrow().doClick(); return null; });
            await(() -> popupTree() != null && popupTree().getSelectionPath() != null);
            edt(() -> { assertEquals("/home/fixture/Documents", path.getText(), "Opening a breadcrumb must not navigate before choosing a node"); return null; });
            clickTreeNode("/home/fixture");
            await(() -> remote.getRowCount() == 4 && path.getText().equals("/home/fixture"));
            edt(() -> {
                var segments = all(named(browser, "sftp.remote"), JButton.class);
                assertTrue(segments.stream().noneMatch(button -> "子目录".equals(button.getToolTipText())), "No separate breadcrumb dropdown arrows");
                ((JButton) named(browser, "sftp.remote.tree")).doClick(); return null;
            });
            await(() -> popupTree() != null);
            escape();
            await(() -> popupTree() == null);
            // A late response may not overwrite a newer navigation.
            edt(() -> { path.setText("/slow"); path.postActionEvent(); path.setText("/home/fixture/Documents"); path.postActionEvent(); return null; });
            await(() -> remote.getRowCount() == 1);
            slow.complete(new RemoteDirectoryListing("/slow", List.of()));
            edt(() -> { assertEquals("/home/fixture/Documents", path.getText()); remote.setRowSelectionInterval(0, 0); ((JButton) named(browser, "sftp.download")).doClick(); return null; });
            await(() -> mockingDetails(service).getInvocations().stream().anyMatch(i -> i.getMethod().getName().equals("download")));
            verify(service).download(eq(session), argThat(r -> r.localPath().equals(temporary.resolve("notes.txt")) && r.remotePath().equals("/home/fixture/Documents/notes.txt")), any());
            edt(() -> {
                // The same rounded menu host serves the context menu and ancestor list.
                var cell = remote.getCellRect(0, 0, true);
                remote.dispatchEvent(new java.awt.event.MouseEvent(remote, java.awt.event.MouseEvent.MOUSE_RELEASED,
                        System.currentTimeMillis(), 0, cell.x + 30, cell.y + 10, 1, true, java.awt.event.MouseEvent.BUTTON3));
                return null;
            });
            await(() -> popupList() != null);
            edt(() -> { assertRoundedPopup(popupList()); capture(frame, "sftp-context-rounded.png"); return null; });
            escape(); await(() -> popupList() == null);
            edt(() -> {
                path.setText("/home/fixture"); path.postActionEvent();
                frame.setSize(340, 680); return null;
            });
            var remoteScroll = (JScrollPane) named(browser, "sftp.remote.scroll");
            await(() -> remote.getRowCount() == 4 && remoteScroll.getViewport().getWidth() < 360);
            edt(() -> {
                JButton ancestors = all(named(browser, "sftp.local"), JButton.class).stream()
                        .filter(button -> "上级目录".equals(button.getToolTipText()) && button.isShowing()).findFirst().orElseThrow();
                ancestors.doClick(); return null;
            });
            await(() -> popupList() != null);
            edt(() -> { assertRoundedPopup(popupList()); capture(frame, "sftp-ancestors-rounded.png"); return null; });
            escape(); await(() -> popupList() == null);
            edt(() -> {
                assertTrue(remoteScroll.getHorizontalScrollBar().isShowing());
                for (JButton button : all(browser, JButton.class)) {
                    if (button.isShowing() && SwingUtilities.getAncestorOfClass(JScrollBar.class, button) == null) {
                        assertTrue(button.getWidth() >= 16, button.getToolTipText());
                    }
                }
                snapshot(frame, "sftp-narrow-dark.png");
                SwingTheme.install(AppTheme.LIGHT, "#3574f0", "SansSerif", 13); SwingTheme.update(frame); frame.validate();
                snapshot(frame, "sftp-narrow-light.png");
                browser.disconnected();
                assertFalse(((JButton) named(browser, "sftp.upload")).isEnabled());
                assertFalse(((JButton) named(browser, "sftp.download")).isEnabled());
                browser.close(); return null;
            });
        } finally { edt(() -> { browser.close(); frame.dispose(); return null; }); }
    }
    private static void escape() throws Exception {
        await(() -> {
            Window focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusedWindow();
            return focused != null && (named(focused, "sftp.directoryTree") != null || named(focused, "popup.list") != null);
        });
        Robot robot = new Robot(); robot.setAutoDelay(60); robot.waitForIdle(); robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE); robot.waitForIdle();
    }
    private static JList<?> popupList() {
        for (Window window : Window.getWindows()) if (window.isShowing()) {
            Component match = named(window, "popup.list"); if (match instanceof JList<?> list && list.isShowing()) return list;
        }
        return null;
    }
    private static void assertRoundedPopup(Component popup) {
        Window host = SwingUtilities.getWindowAncestor(popup);
        assertNotNull(named(host, "idea.popupSurface"), "All file menus must share the rounded surface");
    }
    private static void capture(JFrame frame, String name) {
        try {
            JList<?> list = popupList();
            JRootPane root = list == null ? frame.getRootPane() : ((JWindow) SwingUtilities.getWindowAncestor(list)).getRootPane();
            BufferedImage image = new BufferedImage(root.getWidth(), root.getHeight(), BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics(); root.printAll(graphics); graphics.dispose();
            javax.imageio.ImageIO.write(image, "png", Path.of("../ui/target/review/" + name).toFile());
        } catch (Exception error) { throw new RuntimeException(error); }
    }
    private static void clickTreeNode(String name) throws Exception {
        edt(() -> {
            JTree tree = popupTree(); assertNotNull(tree);
            for (int row = 0; row < tree.getRowCount(); row++) {
                var path = tree.getPathForRow(row);
                if (!name.equals(path.getLastPathComponent().toString())) continue;
                Rectangle bounds = tree.getPathBounds(path);
                int x = bounds.x + Math.min(32, bounds.width - 2), y = bounds.y + bounds.height / 2;
                // Explicit counts keep this regression independent of OS double-click timing.
                for (int count = 1; count <= 2; count++) {
                    long time = System.currentTimeMillis();
                    tree.dispatchEvent(new java.awt.event.MouseEvent(tree, java.awt.event.MouseEvent.MOUSE_PRESSED,
                            time, java.awt.event.InputEvent.BUTTON1_DOWN_MASK, x, y, count, false, java.awt.event.MouseEvent.BUTTON1));
                    tree.dispatchEvent(new java.awt.event.MouseEvent(tree, java.awt.event.MouseEvent.MOUSE_RELEASED,
                            time + 1, 0, x, y, count, false, java.awt.event.MouseEvent.BUTTON1));
                    if (count == 1) assertNotNull(popupTree(), "A single click must only select; the tree stays open");
                }
                return null;
            }
            throw new AssertionError("Missing visible tree node: " + name);
        });
    }
    private static RemoteFileEntry dir(String path, String name) { return new RemoteFileEntry(path, name, RemoteFileType.DIRECTORY, 0, "rwxr-xr-x", Instant.parse("2026-10-14T09:00:00Z"), 1000, 1000); }
    private static RemoteFileEntry file(String path, String name) { return new RemoteFileEntry(path, name, RemoteFileType.FILE, 24576, "rw-r--r--", Instant.parse("2026-10-14T09:00:00Z"), 1000, 1000); }
    private static JTree popupTree() {
        for (Window window : Window.getWindows()) if (window.isShowing()) {
            Component found = named(window, "sftp.directoryTree"); if (found instanceof JTree tree && tree.isShowing()) return tree;
        }
        return null;
    }
    private static <T> List<T> all(Component root, Class<T> type) {
        java.util.ArrayList<T> result = new java.util.ArrayList<>(); if (type.isInstance(root)) result.add(type.cast(root));
        if (root instanceof Container parent) for (Component child : parent.getComponents()) result.addAll(all(child, type)); return result;
    }
}
