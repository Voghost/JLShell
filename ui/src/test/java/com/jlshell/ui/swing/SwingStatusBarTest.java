package com.jlshell.ui.swing;

import com.jlshell.core.support.RecentApplicationLogs;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="jlshell.ui.smoke",matches="true")
class SwingStatusBarTest {
    @Test void onlyTheSummaryAndRealCardsOpenAndSelectionSurvivesRefresh() throws Exception {
        var expected = new ArrayList<RecentApplicationLogs.Entry>();
        var opened = new ArrayList<RecentApplicationLogs.Entry>();
        var cleanup = new AtomicReference<Runnable>(() -> {});
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
                var logs = new RecentApplicationLogs();
                var bar = new SwingStatusBar(key -> key, logs);
                var frame = new JFrame();
                cleanup.set(() -> { bar.close(); frame.dispose(); });
                bar.onNotification(opened::add);
                frame.add(bar, BorderLayout.SOUTH);
                frame.setSize(960, 540);
                frame.setVisible(true);
                frame.validate();
                var trigger = find(bar, "status.logs");
                assertTrue(trigger.getWidth() <= trigger.getPreferredSize().width);
                assertNotSame(trigger, SwingUtilities.getDeepestComponentAt(bar, bar.getWidth()/2, bar.getHeight()/2));
                Instant now = Instant.now();
                logs.append(now, "INFO", "Workbench", "Long message ".repeat(250));
                bar.refresh();
                frame.validate();
                assertTrue(trigger.getWidth() <= bar.getWidth() * 2 / 5);
                assertTrue(trigger.getText().endsWith("...") || trigger.getText().endsWith("…"));
                logs.clear(null);
                // These have indistinguishable summaries and timestamps but distinct destinations.
                logs.append(now, "SUCCESS", "AI", "JLShell AI",
                        new RecentApplicationLogs.Plugin(null, "agent", java.util.UUID.randomUUID()));
                logs.append(now, "SUCCESS", "AI", "JLShell AI",
                        new RecentApplicationLogs.Plugin(null, "agent", java.util.UUID.randomUUID()));
                bar.refresh();
                trigger.doClick(0);
                Window popup = contentPopup();
                JList<?> list = findList(popup);
                Rectangle second = list.getCellBounds(1, 1);
                click(list, second.x + 8, second.y + second.height + 10);
                click(list, second.x + 8, second.y + second.height - 1);
                assertTrue(popup.isShowing(), "Gaps and blank space do not activate the closest row");
                assertTrue(list.isSelectionEmpty());
                list.setSelectedIndex(1);
                long id = ((RecentApplicationLogs.Entry) list.getSelectedValue()).id();
                logs.markAllRead();
                logs.append(now, "ERROR", "Connection", "Failed");
                bar.refresh();
                assertEquals(2, list.getSelectedIndex());
                var item = (RecentApplicationLogs.Entry) list.getSelectedValue();
                assertEquals(id, item.id());
                assertFalse(item.unread());
                assertEquals("notifications.ai.done", bar.notificationMessage(item));
                expected.add(item);
                int shortcut = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
                assertEquals("copy", list.getInputMap().get(KeyStroke.getKeyStroke(KeyEvent.VK_C, shortcut)));
                Object enter = list.getInputMap().get(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0));
                list.getActionMap().get(enter).actionPerformed(null);
                assertFalse(popup.isShowing());
                trigger.doClick(0);
                Window next = contentPopup();
                JList<?> cards = findList(next);
                Rectangle first = cards.getCellBounds(0, 0);
                mouse(cards, MouseEvent.MOUSE_PRESSED, 24, first.y + 10);
                logs.append(now, "SUCCESS", "Transfer", "done");
                bar.refresh();
                mouse(cards, MouseEvent.MOUSE_RELEASED, 24, first.y + 10);
                mouse(cards, MouseEvent.MOUSE_CLICKED, 24, first.y + 10);
                assertTrue(next.isShowing(), "Don't follow an unrelated row that arrived mid-click");
                expected.add((RecentApplicationLogs.Entry) cards.getModel().getElementAt(0));
                click(cards, 24, first.y + first.height / 2);
                assertFalse(next.isShowing());
                assertTrue(opened.isEmpty(), "Navigation runs after popup disposal and focus transfer");
            });
            SwingUtilities.invokeAndWait(() -> assertEquals(expected, opened));
        } finally {
            SwingUtilities.invokeAndWait(cleanup.get());
        }
    }

    private static Window contentPopup() {
        return java.util.Arrays.stream(Window.getWindows())
                .filter(window -> window.isShowing() && "idea.contentPopup".equals(window.getName()))
                .findFirst().orElseThrow();
    }

    private static void click(JList<?> list, int x, int y) {
        for (int type : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED}) {
            mouse(list, type, x, y);
        }
    }

    private static void mouse(JList<?> list, int type, int x, int y) {
        list.dispatchEvent(new MouseEvent(list, type, System.currentTimeMillis(), 0, x, y, 1, false, MouseEvent.BUTTON1));
    }

    @Test void retainsHeightAndShowsSimpleActivitiesInRoundedPopups() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            for (var theme : AppTheme.values()) {
                SwingTheme.install(theme,"#3574f0",null,13);
                var logs=new RecentApplicationLogs();
                var i18n = new com.jlshell.ui.service.I18nService(java.util.Locale.SIMPLIFIED_CHINESE);
                var bar=new SwingStatusBar(i18n::get,logs);
                var frame=new JFrame();
                try {
                    JLabel old=new JLabel(" "); old.setBorder(BorderFactory.createEmptyBorder(3,12,3,12));
                    assertEquals(old.getPreferredSize().height,bar.getPreferredSize().height);
                    logs.append(Instant.parse("2026-11-01T15:48:12Z"),"INFO","Workbench","已连接到开发服务器");
                    bar.sources(()->new SwingStatusBar.SessionInfo("test","user@example.invalid:22",false,"connected",Instant.now().minusSeconds(123),"UTF-8 · 80 × 24","UTF-8"),()->List.of(new SwingStatusBar.TransferItem("upload.zip · 31 / 50 MB", null, true)));
                    frame.add(new JPanel()); frame.add(bar,BorderLayout.SOUTH);frame.setSize(900,500);frame.setVisible(true);frame.validate();bar.refresh();
                    int height=bar.getHeight();assertEquals(old.getPreferredSize().height,height);
                    JButton session=find(bar,"status.session");assertTrue(session.getText().contains("SSH"));
                    assertTrue(find(bar,"status.transfers").isVisible());
                    var desktop = new java.util.concurrent.atomic.AtomicBoolean(true);
                    bar.configureNotifications(true, desktop::set);
                    find(bar,"status.logs").doClick();
                    var popup = java.util.Arrays.stream(Window.getWindows()).filter(w -> w.isShowing() && "idea.contentPopup".equals(w.getName())).findFirst().orElseThrow();
                    if (com.formdev.flatlaf.util.SystemInfo.isWindows_10_orLater) {
                        var center = assertInstanceOf(JWindow.class, popup);
                        assertTrue(center.isOpaque());
                        assertEquals(Boolean.TRUE, center.getRootPane().getClientProperty("JLShell.shapedPopup"));
                    }
                    JList<?> activities=findList(popup); assertEquals(1, activities.getModel().getSize());
                    var entry=(RecentApplicationLogs.Entry)activities.getModel().getElementAt(0);
                    assertEquals("已连接到开发服务器",entry.message());
                    assertFalse(find(bar,"status.logs").getText().contains("INFO"));
                    assertNotNull(findNamed(popup,"idea.popupSurface"));
                    assertEquals(height,bar.getHeight());assertTrue(popup.getLocationOnScreen().y<bar.getLocationOnScreen().y);
                    try {
                        var pane=frame.getRootPane();
                        var image=new java.awt.image.BufferedImage(pane.getWidth(),pane.getHeight(),java.awt.image.BufferedImage.TYPE_INT_RGB);
                        var g=image.createGraphics();try{pane.printAll(g);}finally{g.dispose();}
                        var expanded=new java.awt.image.BufferedImage(popup.getWidth(),popup.getHeight(),java.awt.image.BufferedImage.TYPE_INT_RGB);
                        var pg=expanded.createGraphics();try{popup.printAll(pg);}finally{pg.dispose();}
                        var expandedPath=java.nio.file.Path.of("target/review/statusbar-logs-"+theme.name().toLowerCase()+".png");
                        java.nio.file.Files.createDirectories(expandedPath.getParent());javax.imageio.ImageIO.write(expanded,"png",expandedPath.toFile());
                        var path=java.nio.file.Path.of("target/review/statusbar-"+theme.name().toLowerCase()+".png");
                        java.nio.file.Files.createDirectories(path.getParent());javax.imageio.ImageIO.write(image,"png",path.toFile());
                    } catch(java.io.IOException error){throw new java.io.UncheckedIOException(error);}
                    ((JCheckBox) findNamed(popup,"notifications.desktop")).doClick(0);
                    assertFalse(desktop.get());
                    logs.append(Instant.now(), "SUCCESS", "AI", "JLShell AI");
                    bar.refresh();
                    ((JToggleButton) findNamed(popup,"notifications.AI")).doClick(0);
                    assertEquals(1, activities.getModel().getSize());
                    var target = new RecentApplicationLogs.Plugin(null, "agent", java.util.UUID.randomUUID());
                    logs.append(Instant.now(), "PENDING", "AI", "JLShell AI", target);
                    bar.refresh();
                    assertEquals(2, activities.getModel().getSize());
                    var request = (RecentApplicationLogs.Entry) activities.getModel().getElementAt(0);
                    assertEquals(i18n.get("notifications.ai.approval"), bar.notificationMessage(request));
                    assertTrue(find(bar, "status.logs").getText().contains("批准"));
                    assertNotNull(SwingTheme.color("notificationPending"));
                    logs.dismissApproval(target);
                    bar.refresh();
                    assertEquals(1, activities.getModel().getSize());
                    logs.append(Instant.now(), "ERROR", "Connection", "failed");
                    bar.refresh();
                    assertEquals(1, activities.getModel().getSize());
                    assertEquals("AI", ((RecentApplicationLogs.Entry)activities.getModel().getElementAt(0)).source());
                    find(popup, "notifications.read").doClick(0);
                    assertTrue(logs.snapshot().stream().noneMatch(RecentApplicationLogs.Entry::unread));
                    find(popup, "notifications.clear").doClick(0);
                    bar.refresh();
                    assertEquals(0, activities.getModel().getSize());
                    assertEquals(2, logs.snapshot().size());
                    ((JToggleButton) findNamed(popup,"notifications.ALL")).doClick(0);
                    assertEquals(2, activities.getModel().getSize());
                    find(bar,"status.logs").requestFocusInWindow();
                    session.doClick();assertEquals(height,bar.getHeight());
                    bar.sources(()->null,List::of);
                    assertFalse(session.isEnabled()); assertFalse(find(bar,"status.transfers").isVisible());
                    assertFalse(find(bar,"status.encoding").isVisible());
                    assertEquals(height,bar.getPreferredSize().height);
                } finally {bar.close();frame.dispose();}
            }
        }).get(15,TimeUnit.SECONDS);
    }
    private static JButton find(Container root,String name){for(Component c:root.getComponents()){if(name.equals(c.getName()))return (JButton)c;if(c instanceof Container parent){JButton found=find(parent,name);if(found!=null)return found;}}return null;}
    private static JList<?> findList(Container root){for(Component c:root.getComponents()){if(c instanceof JList<?> list)return list;if(c instanceof Container parent){var found=findList(parent);if(found!=null)return found;}}return null;}
    private static Component findNamed(Container root,String name){for(Component c:root.getComponents()){if(name.equals(c.getName()))return c;if(c instanceof Container parent){var found=findNamed(parent,name);if(found!=null)return found;}}return null;}
}
