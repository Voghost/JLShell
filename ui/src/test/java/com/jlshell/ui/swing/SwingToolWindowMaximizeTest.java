package com.jlshell.ui.swing;

import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.core.support.RecentApplicationLogs;
import com.jlshell.plugin.loader.store.WorkbenchOptions;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.support.UiThread;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.view.PluginsTabView;
import com.jlshell.ui.model.WorkspacePage;
import com.jlshell.ui.model.WorkspaceTabs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class SwingToolWindowMaximizeTest {
    @BeforeAll static void toolkit() throws Exception {
    }

    @org.junit.jupiter.api.Test
    void terminalFocusPreservesWorkspacesAndRestoresOnClose() throws Exception {
        Fixture ssh = fixture(false);
        SwingExecutors.runOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
            try (var workbench = new SwingWorkbench(actions, Map.of())) {
                workbench.show();
                var frame = workbench.frame();
                var button = named(frame, "workspace.terminalFocus", JButton.class);
                var rail = named(frame, "workspace.leftStripe", JPanel.class);
                var connections = named(frame, "workspace.connectionTree", JScrollPane.class);
                assertFalse(button.isShowing());
                workbench.setTerminalFocusMode(true);
                assertFalse(workbench.isTerminalFocusMode());

                var local = new JTextArea("local");
                workbench.addTab("ssh", "SSH", ssh.view, noop);
                workbench.addTab("local", "Local", local, noop);
                workbench.splitTab("local", JSplitPane.HORIZONTAL_SPLIT);
                workbench.selectTab("ssh");
                ssh.view.selectPage(1, true);
                frame.validate();
                var sshHost = ssh.view.getParent();
                var localHost = local.getParent();
                var tabs = SwingUtilities.getAncestorOfClass(JTabbedPane.class, sshHost);
                assertTrue(ssh.files.isShowing());
                assertTrue(local.isShowing());
                assertTrue(button.isShowing());

                workbench.setTerminalFocusShortcut("Test shortcut");
                button.doClick();
                frame.validate();
                assertTrue(workbench.isTerminalFocusMode());
                assertTrue(button.getToolTipText().contains("Test shortcut"));
                assertTrue(button.isShowing());
                assertFalse(tabs.isShowing());
                assertFalse(rail.isShowing());
                assertFalse(ssh.files.isShowing());
                assertFalse(local.isShowing());
                assertTrue(ssh.view.isShowing());
                assertEquals(frame.getContentPane().getWidth(), ssh.view.getWidth());
                assertEquals(frame.getContentPane().getHeight() - 34, ssh.view.getHeight());

                button.doClick();
                frame.validate();
                assertFalse(workbench.isTerminalFocusMode());
                assertSame(sshHost, ssh.view.getParent());
                assertTrue(tabs.isShowing());
                assertTrue(rail.isShowing());
                assertTrue(ssh.files.isShowing());

                workbench.setSidebarVisible(false);
                workbench.setTerminalFocusMode(true);
                workbench.selectTab("local");
                frame.validate();
                assertTrue(workbench.isTerminalFocusMode());
                assertTrue(local.isShowing());
                assertEquals(frame.getContentPane().getWidth(), local.getWidth());
                assertSame(sshHost, ssh.view.getParent());
                workbench.addProgramWorkspace("agent", "Agent", new JPanel(), new JPanel());
                frame.validate();
                assertFalse(button.isShowing());
                assertFalse(workbench.isTerminalFocusMode());
                assertSame(localHost, local.getParent());
                workbench.selectTab("local");
                workbench.setTerminalFocusMode(true);
                workbench.removeTab("local");
                frame.validate();
                assertFalse(workbench.isTerminalFocusMode());
                assertTrue(ssh.view.isShowing());
                // A hidden connection section can be detached from the sidebar entirely.
                assertFalse(connections.isShowing());
                workbench.removeTab("ssh");
                assertFalse(button.isShowing());
            }
        }).get(15, TimeUnit.SECONDS);
    }

    @org.junit.jupiter.api.Test
    void programWorkbenchFillsMainWindowAndKeepsNavigationBelowConnections() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var view = new java.util.concurrent.atomic.AtomicReference<SwingWorkbench>();
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop,
                    () -> view.get().setSidebarVisible(!named(view.get().frame(), "workspace.connectionStripe", JButton.class).isSelected()), noop,
                    connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
            var workbench = new SwingWorkbench(actions, Map.of());
            try {
                view.set(workbench);
                var terminal = new JPanel();
                var program = new JPanel();
                var history = new JPanel();
                workbench.setWelcomeTools(List.of(new SwingWorkbench.ProgramTool("assistant", "AI Agent",
                        () -> {
                            if (!workbench.revealProgramWorkspace("assistant"))
                                workbench.addProgramWorkspace("assistant", "AI Agent", program, history);
                        }), new SwingWorkbench.ProgramTool("example.storage", "Database",
                                new WorkbenchOptions("database", 100, true, false), () ->
                                workbench.addProgramWorkspace("example.storage", "Database", new JPanel(), new JPanel()))));
                workbench.show();
                workbench.addTab("terminal", "Terminal", terminal, noop);
                var frame = workbench.frame();
                var rail = named(frame, "workspace.leftStripe", JPanel.class);
                var shortcut = (JToggleButton) named(rail, "workspace.programStripe", JPanel.class).getComponent(1);
                var connectionButton = named(rail, "workspace.connectionStripe", JButton.class);
                var database = (JToggleButton) shortcut.getParent().getComponent(0);
                assertEquals(WorkbenchIcon.Kind.CHAT, ((WorkbenchIcon) shortcut.getIcon()).kind());
                assertEquals(WorkbenchIcon.Kind.DATABASE, ((WorkbenchIcon) database.getIcon()).kind());
                database.doClick();
                frame.validate();
                assertTrue(database.isSelected());
                assertFalse(connectionButton.isSelected());
                assertNull(named(frame, "workspace.sidebarSections", JSplitPane.class).getTopComponent());
                connectionButton.doClick();
                frame.validate();
                assertTrue(connectionButton.isSelected());
                assertFalse(database.isSelected());
                assertTrue(terminal.isShowing());
                database.doClick();
                frame.validate();
                assertTrue(database.isSelected());
                assertFalse(terminal.isShowing());
                database.doClick();
                frame.validate();
                assertFalse(database.isSelected());
                assertFalse(terminal.isShowing(), "Folding navigation must preserve the workbench");
                connectionButton.doClick();
                assertTrue(connectionButton.isSelected(), "Switching from an exclusive tool must keep SSH visible");
                frame.validate();
                assertTrue(terminal.isShowing());
                var connections = named(frame, "workspace.connectionTree", JScrollPane.class);
                var sidebar = named(frame, "workspace.sidebarSections", JSplitPane.class);
                var connect = named(frame, "workspace.connect", JButton.class);
                connectionButton.doClick();
                frame.validate();
                assertFalse(sidebar.isShowing());
                shortcut.doClick();
                frame.validate();
                var navigation = named(frame, "workspace.programNavigation", JPanel.class);
                assertTrue(history.isShowing());
                assertTrue(shortcut.isSelected());
                assertFalse(connectionButton.isSelected());
                assertFalse(connections.isShowing());
                assertEquals(sidebar.getHeight(), navigation.getHeight());
                assertEquals(0, sidebar.getDividerSize());
                shortcut.doClick();
                frame.validate();
                assertFalse(sidebar.isShowing());
                assertTrue(workbench.revealProgramWorkspace("assistant"));
                assertFalse(history.isShowing(), "Revealing the active chat must preserve folded navigation");
                assertFalse(shortcut.isSelected());
                assertTrue(program.isShowing());
                connectionButton.doClick();
                frame.validate();
                assertTrue(connections.isShowing());
                assertTrue(connectionButton.isSelected());
                assertFalse(history.isShowing());
                assertEquals(sidebar.getHeight(), sidebar.getTopComponent().getHeight());
                shortcut.doClick();
                frame.validate();
                assertInstanceOf(IslandPanel.class, sidebar.getTopComponent());
                assertInstanceOf(IslandPanel.class, sidebar.getBottomComponent());
                assertSame(navigation, sidebar.getBottomComponent());
                assertTrue(SwingUtilities.isDescendingFrom(connect, sidebar.getTopComponent()));
                assertTrue(SwingUtilities.isDescendingFrom(connections, sidebar.getTopComponent()));
                assertEquals(4, sidebar.getDividerSize());
                assertEquals(sidebar.getTopComponent().getWidth(), navigation.getWidth());
                assertTrue(shortcut.isSelected());
                assertTrue(connections.isShowing());
                assertTrue(history.isShowing());
                assertTrue(program.isShowing());
                assertFalse(terminal.isShowing());
                assertSame(frame, SwingUtilities.getWindowAncestor(program));
                assertSame(frame, SwingUtilities.getWindowAncestor(history));
                int treeBottom = SwingUtilities.convertPoint(connections, 0, connections.getHeight(), frame).y;
                assertTrue(SwingUtilities.convertPoint(navigation, 0, 0, frame).y >= treeBottom);
                int buttonBottom = SwingUtilities.convertPoint(connect, 0, connect.getHeight(), frame).y;
                assertTrue(buttonBottom <= SwingUtilities.convertPoint(navigation, 0, 0, frame).y);
                assertTrue(SwingUtilities.convertPoint(program, 0, 0, frame).x
                        >= SwingUtilities.convertPoint(connections, connections.getWidth(), 0, frame).x);
                assertTrue(sidebar.isEnabled());
                int initialHeight = navigation.getHeight();
                int initialDivider = sidebar.getTopComponent().getHeight();
                sidebar.setDividerLocation(initialDivider - 50);
                frame.validate();
                assertTrue(navigation.getHeight() > initialHeight);
                sidebar.setDividerLocation(initialDivider + 30);
                frame.validate();
                assertTrue(navigation.getHeight() < initialHeight);

                int resized = navigation.getHeight();
                connectionButton.doClick();
                frame.validate();
                assertTrue(history.isShowing());
                assertFalse(connect.isShowing());
                assertEquals(sidebar.getHeight(), navigation.getHeight());
                connectionButton.doClick();
                frame.validate();
                assertEquals(resized, navigation.getHeight(), 1);
                shortcut.doClick();
                frame.validate();
                assertFalse(history.isShowing());
                assertTrue(connections.isShowing());
                assertTrue(program.isShowing());
                shortcut.doClick();
                frame.validate();
                assertEquals(resized, navigation.getHeight(), 1);

                workbench.selectTab("terminal", false);
                assertTrue(program.isShowing(), "A non-focused terminal update must preserve the Agent view");
                workbench.selectTab("terminal");
                frame.validate();
                assertTrue(terminal.isShowing());
                assertTrue(history.isShowing(), "Chat navigation stays available from the terminal");
                assertTrue(shortcut.isSelected());
                shortcut.doClick();
                frame.validate();
                assertFalse(history.isShowing());
                shortcut.doClick();
                frame.validate();
                assertTrue(history.isShowing());
                assertTrue(terminal.isShowing());
                workbench.setNavigationFocusMode(true);
                assertFalse(history.isShowing());
                workbench.setNavigationFocusMode(false);
                frame.validate();
                assertTrue(history.isShowing());
                assertTrue(workbench.revealProgramWorkspace("assistant"));
                frame.validate();
                assertTrue(program.isShowing());
                workbench.retainProgramWorkspaces(java.util.Set.of());
                assertFalse(history.isShowing());
            } finally {
                workbench.close();
            }
        }).get(15, TimeUnit.SECONDS);
    }

    @org.junit.jupiter.api.Test
    void usesPluginPreferredWidthWithSavedLayoutAndRemembersItsOwnResize() throws Exception {
        Fixture plugin = fixture(false);
        var saved = new java.util.concurrent.atomic.AtomicReference<String>();
        var resized = new java.util.concurrent.atomic.AtomicInteger();
        var requestedResize = new java.util.concurrent.atomic.AtomicInteger(600);
        var workbench = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
            plugin.editor.setPreferredSize(new Dimension(870, 620));
            plugin.editor.setMinimumSize(new Dimension(340, 360));
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()),
                    (key, value) -> { if (ToolDockState.SETTING.equals(key)) saved.set(value); }, noop);
            var view = new SwingWorkbench(actions, Map.of(ToolDockState.SETTING, "1|280|112|380"));
            view.addTab("first", "Server", plugin.view, noop);
            view.frame().setSize(1800, 1000); view.show();
            return view;
        }).get(10, TimeUnit.SECONDS);
        try {
            SwingExecutors.runOnEdtAsync(() -> {
                plugin.view.selectPage(3, true);
                var frame = workbench.frame(); frame.validate();
                var panel = named(frame, "right.toolWindow", JPanel.class);
                var split = named(frame, "workspace.rightSplit", JSplitPane.class);
                var maximize = named(frame, "workspace.maximizeTool", JButton.class);
                var maximizeIcon = maximize.getIcon();
                split.dispatchEvent(new java.awt.event.ComponentEvent(split, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
                assertSame(maximizeIcon, maximize.getIcon(), "连续调整窗口大小不应重建右侧工具栏图标");
                int screenWidth = frame.getGraphicsConfiguration().getBounds().width;
                if (screenWidth >= 1600) {
                    assertTrue(plugin.editor.getWidth() >= 870,
                            "A stored generic layout must not shrink the plugin's declared width: " + panel.getSize());
                } else {
                    assertTrue(plugin.editor.getWidth() >= 340,
                            "The dock must honor the plugin minimum when the display cannot fit its preferred width: " + panel.getSize());
                }
                split.setDividerLocation(split.getWidth() - 604); frame.validate();
                resized.set(panel.getWidth());
            }).get(15, TimeUnit.SECONDS);
            // Let Swing finish the divider/property-change event before switching tools.
            SwingExecutors.runOnEdtAsync(() -> {
                var frame = workbench.frame(); frame.validate();
                var panel = named(frame, "right.toolWindow", JPanel.class);
                int screenWidth = frame.getGraphicsConfiguration().getBounds().width;
                plugin.view.selectPage(1, true); frame.validate();
                plugin.view.selectPage(3, true); frame.validate();
                if (screenWidth >= 1600) assertEquals(resized.get(), panel.getWidth(), 4);
                else assertTrue(panel.getWidth() >= 340 && panel.getWidth() <= resized.get() + 4,
                        "A constrained display may clamp the user's width, but must preserve the plugin minimum and not exceed the requested size: " + panel.getSize());
                // A small window clamps the actual dock; it must not overwrite the requested width.
                frame.setSize(900, 700); frame.validate();
            }).get(15, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                var frame = workbench.frame(); frame.validate();
                assertTrue(named(frame, "right.toolWindow", JPanel.class).getWidth() < 600);
                frame.setSize(1800, 1000); frame.validate();
            }).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                var frame = workbench.frame(); frame.validate();
                int screenWidth = frame.getGraphicsConfiguration().getBounds().width;
                plugin.view.selectPage(3, true); frame.validate();
                var panel = named(frame, "right.toolWindow", JPanel.class);
                if (screenWidth >= 1600) assertEquals(resized.get(), panel.getWidth(), 4);
                else assertTrue(panel.getWidth() >= 340 && panel.getWidth() <= resized.get() + 4,
                        "A constrained display may clamp the restored tool width: " + panel.getSize());
                workbench.moveTool("plugin:test.editor", ToolDockState.Anchor.BOTTOM_RIGHT); frame.validate();
                int screenHeight = frame.getGraphicsConfiguration().getBounds().height;
                if (screenHeight >= 900)
                    assertTrue(plugin.editor.getHeight() >= 620, "Bottom dock must honor the plugin's preferred height when the display can fit it");
                else
                    assertTrue(plugin.editor.getHeight() >= 360, "A constrained display must still honor the plugin's minimum height");
                captureDrag(frame, "plugin-declared-size");
            }).get(15, TimeUnit.SECONDS);
        } finally {
            SwingExecutors.runOnEdtAsync(workbench::close).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
        }
        var restored = ToolDockState.decode(saved.get());
        assertEquals(requestedResize.get(), restored.widths.get("plugin:test.editor"), 4);
    }

    @org.junit.jupiter.api.Test
    void refreshesDetachedSessionToolsWhenAnotherWindowAlreadyInstalledTheTheme() throws Exception {
        Fixture first = fixture(false), second = fixture(false);
        SwingExecutors.runOnEdtAsync(() -> {
            var i18n = new I18nService(Locale.ENGLISH);
            SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
            try (var workbench = new SwingWorkbench(actions, Map.of())) {
                SwingTheme.update(first.editor);
                first.editor.setText("unsaved plugin text");
                JTable table = new JTable(new Object[][]{{"file.txt"}}, new Object[]{"Name"});
                first.files.add(new JScrollPane(table));
                SwingTheme.update(first.files);
                try (var monitor = new SwingServerMonitor(i18n, type -> CompletableFuture.completedFuture(""))) {
                    first.view.toolWindow().add(monitor);
                    var lightTable = table.getBackground();
                    var lightEditor = first.editor.getForeground();
                    var lightMonitor = monitor.getBackground();
                    workbench.addTab("first", "First", first.view, noop);
                    workbench.addTab("second", "Second", second.view, noop);
                    workbench.moveTool("files", ToolDockState.Anchor.BOTTOM_RIGHT);
                    workbench.selectTab("first");
                    first.view.selectPage(3, true);
                    assertTrue(SwingUtilities.isDescendingFrom(first.editor, workbench.frame()));
                    assertTrue(SwingUtilities.isDescendingFrom(table, workbench.frame()));
                    assertTrue(SwingUtilities.isDescendingFrom(monitor, workbench.frame()));

                    workbench.selectTab("second");
                    assertFalse(SwingUtilities.isDescendingFrom(first.editor, workbench.frame()));
                    assertFalse(SwingUtilities.isDescendingFrom(table, workbench.frame()));
                    assertFalse(SwingUtilities.isDescendingFrom(monitor, workbench.frame()));

                    // Opening themed settings can install the look and feel before the workbench receives it.
                    SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
                    workbench.applyTheme(AppTheme.DARK, "#3574f0", null, 13);
                    assertNotEquals(lightTable, table.getBackground());
                    assertEquals(UIManager.getColor("Table.background"), table.getBackground());
                    assertEquals(UIManager.getColor("TableHeader.foreground"), table.getTableHeader().getForeground());
                    assertNotEquals(lightEditor, first.editor.getForeground());
                    assertEquals(UIManager.getColor("TextArea.foreground"), first.editor.getForeground());
                    assertNotEquals(lightMonitor, monitor.getBackground());
                    assertEquals(UIManager.getColor("Panel.background"), monitor.getBackground());
                    assertEquals(UIManager.getColor("Label.foreground"),
                            descendants(named(monitor, "monitor.cpu", JButton.class)).stream()
                                    .filter(JLabel.class::isInstance)
                                    .filter(label -> !Boolean.TRUE.equals(((JLabel) label).getClientProperty("JLShell.secondaryForeground")))
                                    .findFirst().orElseThrow().getForeground());

                    workbench.selectTab("first");
                    assertTrue(SwingUtilities.isDescendingFrom(table, workbench.frame()));
                    assertTrue(SwingUtilities.isDescendingFrom(monitor, workbench.frame()));
                    assertTrue(SwingUtilities.isDescendingFrom(first.editor, workbench.frame()));
                    assertEquals("unsaved plugin text", first.editor.getText());
                    workbench.selectTab("second");
                    workbench.applyTheme(AppTheme.LIGHT, "#3574f0", null, 13);
                    workbench.selectTab("first");
                    assertEquals(lightTable, table.getBackground());
                    assertEquals(lightEditor, first.editor.getForeground());
                    assertEquals(lightMonitor, monitor.getBackground());
                }
            }
        }).get(15, TimeUnit.SECONDS);
    }

    @ParameterizedTest @EnumSource(AppTheme.class)
    void fillsWorkspaceRestoresLayoutAndRetainsPluginEditorAcrossSessionSwitches(AppTheme theme) throws Exception {
        Fixture first = fixture(false);
        var creates = new java.util.concurrent.atomic.AtomicInteger();
        Fixture second = fixture(true); // 相同插件在不同下标，不能按页码误选其他插件。
        var workbench = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(theme, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(creates::incrementAndGet, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
            var view = new SwingWorkbench(actions, Map.of());
            view.addTab("first", "First", first.view, noop);
            view.addTab("second", "Second", second.view, noop);
            view.frame().setSize(850, 640); // 窄窗口：旧外层宽度不足以容纳铺满时被拉宽的侧栏。
            view.selectTab("first"); view.show();
            return view;
        }).get(10, TimeUnit.SECONDS);
        try {
            SwingExecutors.runOnEdtAsync(() -> {
                first.view.selectPage(3, true);
                var frame = workbench.frame(); frame.validate();
                var rightSplit = named(frame, "workspace.rightSplit", JSplitPane.class);
                int originalDivider = rightSplit.getDividerLocation();
                Container terminalHost = first.view.getParent();
                first.editor.setText("unsaved plugin text");
                var fill = named(frame, "workspace.maximizeTool", JButton.class);
                var panel = named(frame, "right.toolWindow", JPanel.class);
                fill.doClick(); frame.validate();
                assertEquals("workspace.restoreTool", fill.getToolTipText());
                assertFalse(first.view.isShowing());
                assertFalse(named(frame, "monitor.dock", JPanel.class).isShowing());
                assertTrue(first.editor.isShowing());
                var tree = descendants(frame).stream().filter(JTree.class::isInstance).map(JTree.class::cast).findFirst().orElseThrow();
                assertTrue(tree.isShowing(), "Filling workspace must keep the connection sidebar visible and usable");
                var expandedSplit = named(frame, "workspace.maximizedSplit", JSplitPane.class);
                assertEquals(280, expandedSplit.getDividerLocation());
                assertTrue(panel.getWidth() > (frame.getWidth() - 320) * .85);
                assertTrue(SwingUtilities.convertPoint(panel, 0, 0, frame).x > 280);
                var create = descendants(frame).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
                        .filter(button -> "action.newConnection".equals(button.getToolTipText())).findFirst().orElseThrow();
                assertTrue(create.isShowing() && create.isEnabled());
                create.doClick();
                assertEquals(1, creates.get(), "The connection sidebar must remain interactive while the tool is expanded");
                expandedSplit.setDividerLocation(310); frame.validate();
                assertEquals(310, expandedSplit.getDividerLocation());
                workbench.setSidebarVisible(false); frame.validate();
                assertFalse(tree.isShowing());
                workbench.setSidebarVisible(true); frame.validate();
                assertTrue(tree.isShowing());
                assertEquals(310, expandedSplit.getDividerLocation());
                assertSame(terminalHost, first.view.getParent(), "Terminal and its buffer must stay mounted");
                assertTrue(descendants(frame).stream().filter(JButton.class::isInstance)
                        .map(JButton.class::cast).anyMatch(button -> "workspace.openSessions".equals(button.getToolTipText()) && button.isShowing()));
                workbench.selectTab("second"); frame.validate();
                assertEquals(4, second.view.selectedPageIndex());
                assertTrue(second.editor.isShowing());
                assertEquals("workspace.restoreTool", fill.getToolTipText());
                workbench.selectTab("first"); frame.validate();
                assertTrue(first.editor.isShowing());
                assertEquals("unsaved plugin text", first.editor.getText());
                fill.doClick(); frame.validate();
                assertTrue(first.view.isShowing());
                assertTrue(named(frame, "monitor.dock", JPanel.class).isShowing());
                assertTrue(rightSplit.getDividerLocation() >= originalDivider,
                        "A wider sidebar may require more space for the terminal when restoring");
                assertEquals(310, ((JSplitPane) rightSplit.getLeftComponent()).getDividerLocation(),
                        "Sidebar width changes made while expanded must survive restoring: frame=" + frame.getWidth()
                                + " outer=" + rightSplit.getWidth() + "/" + rightSplit.getDividerLocation()
                                + " left=" + rightSplit.getLeftComponent().getWidth()
                                + " right=" + rightSplit.getRightComponent().getWidth());
                assertEquals("workspace.maximizeTool", fill.getToolTipText());
                first.view.selectPage(1, true); // 文件面板使用相同的铺满/还原入口。
                fill.doClick(); frame.validate();
                assertTrue(first.files.isShowing());
                named(frame, "workspace.toolConnection", JButton.class).doClick();
                assertEquals(2, popupList(frame).getModel().getSize());
                clickRow(popupList(frame), 1); frame.validate();
                assertEquals(1, second.view.selectedPageIndex());
                assertTrue(second.files.isShowing());
                assertEquals("workspace.restoreTool", fill.getToolTipText());
                var hide = descendants(panel).stream().filter(JButton.class::isInstance).map(JButton.class::cast)
                        .filter(button -> "workspace.hideTools".equals(button.getToolTipText())).findFirst().orElseThrow();
                hide.doClick(); frame.validate();
                assertTrue(second.view.isShowing());
                assertFalse(panel.isShowing());
                assertEquals("workspace.maximizeTool", fill.getToolTipText());
                second.view.selectPage(1, true); fill.doClick(); frame.validate();
                assertTrue(second.files.isShowing());
                workbench.removeTab("second"); frame.validate();
                assertTrue(first.files.isShowing());
                workbench.removeTab("first"); frame.validate();
                assertTrue(rightSplit.isShowing(), "Closing the last session must restore the welcome workspace");
                assertNull(rightSplit.getRightComponent());
                assertEquals("workspace.maximizeTool", fill.getToolTipText());
            }).get(15, TimeUnit.SECONDS);
        } finally {
            SwingExecutors.runOnEdtAsync(workbench::close).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest @EnumSource(AppTheme.class)
    void connectionTagFiltersOpenedPluginSessionsAndPreservesPagesWhenSwitching(AppTheme theme) throws Exception {
        Fixture first = fixture(false), second = fixture(true), withoutPlugin = fixture(false, false);
        var selected = new java.util.concurrent.atomic.AtomicReference<Object>();
        var connections = new java.util.concurrent.atomic.AtomicInteger();
        var workbench = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(theme, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> connections.incrementAndGet(), items -> {}, project -> {}, folders -> {}, selected::set,
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
            var view = new SwingWorkbench(actions, Map.of());
            view.addTab("first", "Same server", first.view, noop, "user@192.0.2.1:22");
            view.addTab("second", "Same server", second.view, noop, "user@192.0.2.2:22");
            view.addTab("without", "Other session", withoutPlugin.view, noop, "user@192.0.2.3:22");
            view.selectTab("first"); view.show();
            return view;
        }).get(10, TimeUnit.SECONDS);
        try {
            SwingExecutors.runOnEdtAsync(() -> {
                first.view.selectPage(3, true);
                var frame = workbench.frame(); frame.validate();
                var tag = named(frame, "workspace.toolConnection", JButton.class);
                assertEquals("Same server", tag.getText());
                assertTrue(tag.getToolTipText().contains("192.0.2.1:22"));
                assertFalse(tag.isShowing(), "Connection selector is only needed while the workspace is filled");
                named(frame, "workspace.maximizeTool", JButton.class).doClick(); frame.validate();
                assertTrue(tag.isShowing());
                tag.doClick();
                var list = popupList(frame);
                assertEquals(2, list.getModel().getSize(), "Sessions without this plugin must be excluded");
                assertEquals("user@192.0.2.1:22", list.getModel().getElementAt(0).detail());
                assertEquals("user@192.0.2.2:22", list.getModel().getElementAt(1).detail());
                assertEquals("✓", list.getModel().getElementAt(0).shortcut());
                clickRow(list, 1); frame.validate();
                assertEquals("second", selected.get());
                assertEquals(4, second.view.selectedPageIndex(), "Different plugin order must match by ID");
                assertTrue(second.editor.isShowing());
                assertTrue(tag.getToolTipText().contains("192.0.2.2:22"));
                second.editor.setText("second editor unsaved");
                tag.doClick(); clickRow(popupList(frame), 0); frame.validate();
                assertEquals("first", selected.get());
                assertTrue(first.editor.isShowing());
                assertTrue(tag.getToolTipText().contains("192.0.2.1:22"));
                tag.doClick(); clickRow(popupList(frame), 1); frame.validate();
                assertEquals("second editor unsaved", second.editor.getText());
                tag.doClick(); clickRow(popupList(frame), 0); frame.validate();
                tag.doClick(); // 留着弹窗，模拟另一个会话的插件在后台关闭。
                assertEquals(2, popupList(frame).getModel().getSize());
                assertEquals(0, connections.get(), "The tag must switch an existing session, never reconnect");
            }).get(15, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> {
                second.model.remove(second.model.pages().getLast());
                second.view.publishPages();
                return null;
            }).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                var frame = workbench.frame();
                clickRow(popupList(frame), 1); frame.validate();
                assertEquals("first", selected.get(), "A closed plugin in a stale popup cannot switch to another tool");
                assertTrue(first.editor.isShowing());
                var tag = named(frame, "workspace.toolConnection", JButton.class);
                tag.doClick();
                assertEquals(1, popupList(frame).getModel().getSize());
            }).get(10, TimeUnit.SECONDS);
        } finally {
            SwingExecutors.runOnEdtAsync(workbench::close).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest @EnumSource(AppTheme.class)
    void docksEachToolIndependentlyAndRestoresSavedLayout(AppTheme theme) throws Exception {
        Fixture fixture = fixture(false), restoredFixture = fixture(false);
        var saved = new java.util.concurrent.atomic.AtomicReference<String>();
        var workbench = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(theme, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()),
                    (key, value) -> saved.set(value), noop);
            var view = new SwingWorkbench(actions, Map.of());
            view.addTab("first", "Server", fixture.view, noop);
            view.frame().setSize(1200, 800); view.show();
            return view;
        }).get(10, TimeUnit.SECONDS);
        try {
            SwingExecutors.runOnEdtAsync(() -> {
                fixture.editor.setText("unsaved text");
                fixture.view.selectPage(1, true);
                var frame = workbench.frame(); frame.validate();
                var title = named(frame, "workspace.rightToolTitle", JLabel.class);
                var verticalDivider=named(frame,"workspace.verticalSplit",JSplitPane.class);
                verticalDivider.setDividerLocation(verticalDivider.getHeight()-304); frame.validate();
                JPanel bottomBeforeDrop=named(frame,"monitor.dock",JPanel.class);
                Rectangle bottomBounds=SwingUtilities.convertRectangle(bottomBeforeDrop.getParent(),bottomBeforeDrop.getBounds(),frame.getLayeredPane());
                Point destination=SwingUtilities.convertPoint(bottomBeforeDrop,bottomBeforeDrop.getWidth()*3/4,bottomBeforeDrop.getHeight()/2,title);
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_PRESSED,
                        System.currentTimeMillis(), 0, 2, 2, 1, false, java.awt.event.MouseEvent.BUTTON1));
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_DRAGGED,
                        System.currentTimeMillis(), java.awt.event.MouseEvent.BUTTON1_DOWN_MASK,
                        destination.x, destination.y, 0, false, java.awt.event.MouseEvent.NOBUTTON));
                Window dragImage = java.util.Arrays.stream(Window.getWindows()).filter(window -> window.isShowing()
                        && "workspace.toolDragFeedback".equals(window.getName())).findFirst().orElseThrow();
                assertFalse(dragImage.getFocusableWindowState());
                JLabel dragName = named(dragImage, "workspace.dragToolName", JLabel.class);
                assertEquals("Files", dragName.getAccessibleContext().getAccessibleName()); assertNotNull(dragName.getIcon());
                assertTrue(dragImage.getWidth() <= 32,"The drag image must remain an icon, rather than a large text card");
                assertEquals(Cursor.MOVE_CURSOR, title.getCursor().getType());
                assertEquals("workspace.moveToolBottomRight", named(java.util.Arrays.stream(Window.getWindows()).filter(w->w.isShowing()&&"workspace.toolDragHint".equals(w.getName())).findFirst().orElseThrow(), "workspace.dragDestination", JLabel.class).getText());
                Rectangle preview=named(frame,"workspace.toolDropPreview",JComponent.class).getBounds();
                assertEquals(bottomBounds.y,preview.y);assertEquals(bottomBounds.height,preview.height);
                assertEquals(bottomBounds.x+bottomBounds.width/2,preview.x);
                var marker = named(frame, "workspace.toolDropPreview", JComponent.class);
                var originalIcon = dragName.getIcon();
                var parentChanges = new java.util.concurrent.atomic.AtomicInteger();
                marker.addHierarchyListener(event -> {
                    if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.PARENT_CHANGED) != 0) parentChanges.incrementAndGet();
                });
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_DRAGGED,
                        System.currentTimeMillis(), java.awt.event.MouseEvent.BUTTON1_DOWN_MASK,
                        destination.x + 1, destination.y, 0, false, java.awt.event.MouseEvent.NOBUTTON));
                assertSame(originalIcon, dragName.getIcon());
                assertEquals(0, parentChanges.get(), "Moving within the same target should retain the attached overlay");
                JComponent slot=named(frame,"workspace.toolDropSlot",JComponent.class);
                assertTrue(slot.isShowing());assertTrue(slot.getWidth()>=24,"The stripe insertion marker must have icon width: "+slot.getSize());
                captureDrag(frame,"idea-tool-drag-"+theme.name());
                workbench.cancelToolDrag();
                assertFalse(dragImage.isShowing());
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_RELEASED,
                        System.currentTimeMillis(), 0, destination.x, destination.y, 1, false, java.awt.event.MouseEvent.BUTTON1));
                assertEquals(ToolDockState.Anchor.RIGHT, ToolDockState.decode(saved.get()).anchor("files"), "取消拖动不能修改布局");
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_PRESSED,
                        System.currentTimeMillis(), 0, 2, 2, 1, false, java.awt.event.MouseEvent.BUTTON1));
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_DRAGGED,
                        System.currentTimeMillis(), java.awt.event.MouseEvent.BUTTON1_DOWN_MASK,
                        destination.x, destination.y, 0, false, java.awt.event.MouseEvent.NOBUTTON));
                try {
                    var listenerField = SwingWorkbench.class.getDeclaredField("toolDragEventListener");
                    listenerField.setAccessible(true);
                    ((java.awt.event.AWTEventListener) listenerField.get(workbench)).eventDispatched(
                            new java.awt.event.WindowEvent(frame, java.awt.event.WindowEvent.WINDOW_LOST_FOCUS, (Window) null));
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                assertFalse(java.util.Arrays.stream(Window.getWindows()).anyMatch(w -> w.isShowing()
                        && ("workspace.toolDragFeedback".equals(w.getName()) || "workspace.toolDragHint".equals(w.getName()))), "切出应用后应清理浮标和提示");
                assertNull(slot.getParent(), "切出应用后应移除插入占位");
                assertNotEquals(Cursor.MOVE_CURSOR, title.getCursor().getType());
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_PRESSED,
                        System.currentTimeMillis(), 0, 2, 2, 1, false, java.awt.event.MouseEvent.BUTTON1));
                title.dispatchEvent(new java.awt.event.MouseEvent(title, java.awt.event.MouseEvent.MOUSE_DRAGGED,
                        System.currentTimeMillis(), java.awt.event.MouseEvent.BUTTON1_DOWN_MASK,
                        destination.x, destination.y, 0, false, java.awt.event.MouseEvent.NOBUTTON));
                Window currentImage=java.util.Arrays.stream(Window.getWindows()).filter(w->w.isShowing()&&"workspace.toolDragFeedback".equals(w.getName())).findFirst().orElseThrow();
                Point absolute=SwingUtilities.convertPoint(title,destination,frame);SwingUtilities.convertPointToScreen(absolute,frame);
                frame.dispatchEvent(new java.awt.event.MouseEvent(frame,java.awt.event.MouseEvent.MOUSE_RELEASED,
                        System.currentTimeMillis(),0,7,7,absolute.x,absolute.y,1,false,java.awt.event.MouseEvent.BUTTON1));
                frame.validate();
                assertFalse(currentImage.isShowing(), "释放到其他组件时必须清理拖动浮标");
                assertNotEquals(Cursor.MOVE_CURSOR, title.getCursor().getType());
                assertEquals(ToolDockState.Anchor.BOTTOM_RIGHT, ToolDockState.decode(saved.get()).anchor("files"));
                fixture.view.selectPage(3, true); frame.validate();
                assertTrue(fixture.files.isShowing(), "文件应独立保留在底部");
                assertTrue(fixture.editor.isShowing(), "插件仍在右侧同时显示");
                assertTrue(SwingUtilities.isDescendingFrom(fixture.editor, named(frame, "right.toolWindow", JPanel.class)));
                var sourceButton=named(frame,"workspace.stripe."+fixture.view.toolKey(3),JButton.class);
                var firstButton=named(frame,"workspace.stripe.plugins",JButton.class);
                Point beforeFirst=SwingUtilities.convertPoint(firstButton,5,1,sourceButton);
                sourceButton.dispatchEvent(new java.awt.event.MouseEvent(sourceButton,java.awt.event.MouseEvent.MOUSE_PRESSED,System.currentTimeMillis(),0,5,5,1,false,java.awt.event.MouseEvent.BUTTON1));
                sourceButton.dispatchEvent(new java.awt.event.MouseEvent(sourceButton,java.awt.event.MouseEvent.MOUSE_DRAGGED,System.currentTimeMillis(),java.awt.event.MouseEvent.BUTTON1_DOWN_MASK,beforeFirst.x,beforeFirst.y,0,false,java.awt.event.MouseEvent.NOBUTTON));
                sourceButton.dispatchEvent(new java.awt.event.MouseEvent(sourceButton,java.awt.event.MouseEvent.MOUSE_RELEASED,System.currentTimeMillis(),0,beforeFirst.x,beforeFirst.y,1,false,java.awt.event.MouseEvent.BUTTON1));
                frame.validate();
                var topStripe=named(frame,"workspace.rightTopStripe",JPanel.class);
                assertEquals(fixture.view.toolKey(3),((JComponent)topStripe.getComponent(0)).getClientProperty("jlshell.toolKey"),"Reorder inside a stripe must match the shown insertion slot");
                var ordered=ToolDockState.decode(saved.get());
                assertTrue(new java.util.ArrayList<>(ordered.positions.keySet()).indexOf(fixture.view.toolKey(3))<new java.util.ArrayList<>(ordered.positions.keySet()).indexOf("plugins"));
                // A pinned plugin need not have opened a page before it can be reordered.
                var unopened = new JToggleButton("L");
                unopened.setToolTipText("Lazy plugin");
                unopened.putClientProperty("jlshell.pluginKey", "plugin:lazy-test");
                unopened.putClientProperty("jlshell.pageIndex", -1);
                fixture.view.toolNavigation().add(unopened);
                try {
                    var sync = SwingWorkbench.class.getDeclaredMethod("syncToolWindow"); sync.setAccessible(true); sync.invoke(workbench);
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                frame.validate();
                var lazyButton = named(frame, "workspace.stripe.plugin:lazy-test", JButton.class);
                var firstStripe = named(frame, "workspace.rightTopStripe", JPanel.class);
                Component firstStripeButton = firstStripe.getComponent(0);
                Point lazyDestination = SwingUtilities.convertPoint(firstStripeButton, 3, 3, lazyButton);
                lazyButton.dispatchEvent(new java.awt.event.MouseEvent(lazyButton, java.awt.event.MouseEvent.MOUSE_PRESSED,
                        System.currentTimeMillis(), 0, 5, 5, 1, false, java.awt.event.MouseEvent.BUTTON1));
                lazyButton.dispatchEvent(new java.awt.event.MouseEvent(lazyButton, java.awt.event.MouseEvent.MOUSE_DRAGGED,
                        System.currentTimeMillis(), java.awt.event.MouseEvent.BUTTON1_DOWN_MASK, lazyDestination.x, lazyDestination.y, 0, false, java.awt.event.MouseEvent.NOBUTTON));
                lazyButton.dispatchEvent(new java.awt.event.MouseEvent(lazyButton, java.awt.event.MouseEvent.MOUSE_RELEASED,
                        System.currentTimeMillis(), 0, lazyDestination.x, lazyDestination.y, 1, false, java.awt.event.MouseEvent.BUTTON1));
                frame.validate();
                assertEquals("plugin:lazy-test", ((JComponent) firstStripe.getComponent(0)).getClientProperty("jlshell.toolKey"));
                assertEquals(-1, fixture.view.toolIndex("plugin:lazy-test"));
                assertEquals("plugin:lazy-test", ToolDockState.decode(saved.get()).positions.keySet().iterator().next());
                try {
                    var drop = SwingWorkbench.class.getDeclaredMethod("commitToolDrop", String.class, ToolDropGeometry.Target.class, int.class);
                    drop.setAccessible(true);
                    for (var anchor : new ToolDockState.Anchor[]{ToolDockState.Anchor.BOTTOM_LEFT, ToolDockState.Anchor.BOTTOM_RIGHT, ToolDockState.Anchor.RIGHT}) {
                        drop.invoke(workbench, "plugin:lazy-test", new ToolDropGeometry.Target(anchor, new Rectangle(0, 0, 300, 200)), 0);
                        frame.validate();
                        assertEquals(anchor, ToolDockState.decode(saved.get()).anchor("plugin:lazy-test"));
                        String stripeName = switch(anchor) { case RIGHT -> "workspace.rightTopStripe"; case BOTTOM_LEFT -> "workspace.bottomLeftStripe"; case BOTTOM_RIGHT -> "workspace.bottomRightStripe"; };
                        var stripe = named(frame, stripeName, JPanel.class);
                        assertEquals("plugin:lazy-test", ((JComponent)stripe.getComponent(0)).getClientProperty("jlshell.toolKey"));
                        assertEquals(-1, fixture.view.toolIndex("plugin:lazy-test"), "Moving a pinned shortcut must not open the plugin");
                    }
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                workbench.moveTool(fixture.view.toolKey(3), ToolDockState.Anchor.BOTTOM_LEFT); frame.validate();
                assertTrue(fixture.files.isShowing()); assertTrue(fixture.editor.isShowing());
                JLabel activeTitle = named(frame, "workspace.bottomLeftToolTitle", JLabel.class);
                assertEquals(fixture.view.toolTitle(fixture.view.toolKey(3)), activeTitle.getText());
                assertNotNull(activeTitle.getIcon());
                var close = named(frame, "workspace.closeTool.BOTTOM_LEFT", JButton.class);
                var hide = named(frame, "workspace.hideBottomLeft", JButton.class);
                assertTrue(close.isShowing());
                assertSame(hide.getParent(), close.getParent());
                assertTrue(close.getX() > hide.getX());
                named(frame, "workspace.stripe.monitor", JButton.class).doClick();
                frame.validate();
                assertFalse(fixture.editor.isShowing(), "Switching to the monitor must hide the active plugin");
                assertEquals(fixture.view.toolTitle("monitor"), activeTitle.getText());
                assertFalse(close.isShowing());
                named(frame,"workspace.stripe."+fixture.view.toolKey(3),JButton.class).doClick(); frame.validate();
                assertTrue(fixture.editor.isShowing(), "The plugin must reopen from its stripe");
                assertEquals("unsaved text", fixture.editor.getText(), "Switching tools must retain their contents");
                var state = ToolDockState.decode(saved.get());
                assertEquals(ToolDockState.Anchor.BOTTOM_LEFT, state.anchor(fixture.view.toolKey(3)));
                assertEquals(ToolDockState.Anchor.RIGHT, state.anchor("plugins"));
                var bottomDivider = named(frame,"workspace.bottomSplit",JSplitPane.class);
                bottomDivider.setDividerLocation(.7);
                String persisted = ToolDockState.decode(saved.get()).encode();
                var restoreState=ToolDockState.decode(persisted); restoreState.bottomPercent=70;
                persisted=restoreState.encode();
                workbench.restoreDefaultLayout(); frame.validate();
                assertEquals("unsaved text", fixture.editor.getText());
                assertEquals(ToolDockState.Anchor.RIGHT, ToolDockState.decode(saved.get()).anchor("files"));
                fixture.view.selectPage(3, true); frame.validate(); assertTrue(fixture.editor.isShowing());
                Runnable noop = () -> {};
                var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                        connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                        (tab, position) -> {}, (items, folder) -> {},
                        (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
                var restarted = new SwingWorkbench(actions, Map.of(ToolDockState.SETTING, persisted));
                try {
                    restarted.addTab("restored", "Server", restoredFixture.view, noop);
                    restarted.show(); restarted.frame().validate();
                    var restoredDivider=named(restarted.frame(),"workspace.bottomSplit",JSplitPane.class);
                    assertEquals(.7,restoredDivider.getDividerLocation()/(double)(restoredDivider.getWidth()-restoredDivider.getDividerSize()),.02,
                            "Reopening must restore the saved left/right bottom proportion");
                    assertTrue(restoredFixture.files.isShowing(), "重新创建工作台后文件恢复到底部右区");
                    assertTrue(restoredFixture.editor.isShowing(), "恢复布局时应显示上次选中的工具");
                    String pluginStripe = "workspace.stripe." + restoredFixture.view.toolKey(3);
                    named(restarted.frame(), pluginStripe, JButton.class).doClick();
                    restarted.frame().validate(); assertFalse(restoredFixture.editor.isShowing());
                    named(restarted.frame(), pluginStripe, JButton.class).doClick();
                    restarted.frame().validate(); assertTrue(restoredFixture.editor.isShowing());
                    assertTrue(restoredFixture.files.isShowing());
                } finally { restarted.close(); }

            }).get(15, TimeUnit.SECONDS);
        } finally { SwingExecutors.runOnEdtAsync(workbench::close).get(10, TimeUnit.SECONDS); }
    }

    @SuppressWarnings("unchecked")
    @ParameterizedTest @EnumSource(AppTheme.class)
    void fullHeightStripesHideEachDockIndependentlyAndRestoreFromMaximized(AppTheme theme) throws Exception {
        Fixture fixture = fixture(false);
        var saved = new java.util.concurrent.atomic.AtomicReference<String>();
        var workbench = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(theme, "#3574f0", null, 13);
            Runnable noop=()->{};
            var actions=new SwingWorkbench.Actions(noop,noop,noop,noop,noop,noop,noop,noop,noop,
                    connection->{},items->{},project->{},folders->{},tab->{},(tab,position)->{},(items,folder)->{},
                    (item,reply)->reply.accept(List.of()),(tab,reply)->reply.accept(List.of()),(key,value)->saved.set(value),noop);
            var view=new SwingWorkbench(actions,Map.of()); view.addTab("one","Server",fixture.view,noop);
            view.frame().setSize(1200,800); view.show(); return view;
        }).get(10,TimeUnit.SECONDS);
        try {
            SwingExecutors.runOnEdtAsync(()->{
                var frame=workbench.frame();
                fixture.view.selectPage(3,true); fixture.editor.setText("unsaved plugin text");
                workbench.moveTool("files",ToolDockState.Anchor.BOTTOM_RIGHT); frame.validate();
                var left=named(frame,"workspace.leftStripe",JPanel.class);
                var right=named(frame,"workspace.rightStripe",JPanel.class);
                assertEquals(left.getY(),right.getY()); assertEquals(left.getHeight(),right.getHeight());
                var bottom=named(frame,"workspace.bottomRightDock",JPanel.class);
                Point end=SwingUtilities.convertPoint(bottom,0,bottom.getHeight(),frame.getContentPane());
                Point stripeEnd=SwingUtilities.convertPoint(right,0,right.getHeight(),frame.getContentPane());
                assertEquals(end.y,stripeEnd.y,"Right stripe must reach the bottom of the workspace");
                assertTrue(fixture.files.isShowing()); assertTrue(fixture.editor.isShowing());
                JPanel monitorDock=named(frame,"monitor.dock",JPanel.class);
                named(frame,"workspace.hideBottomLeft",JButton.class).doClick(); frame.validate();
                assertFalse(monitorDock.isShowing());
                assertTrue(fixture.files.isShowing()); assertTrue(fixture.editor.isShowing());
                named(frame,"workspace.hideBottomRight",JButton.class).doClick(); frame.validate();
                assertFalse(fixture.files.isShowing()); assertTrue(fixture.editor.isShowing());
                assertFalse(ToolDockState.decode(saved.get()).leftVisible);
                assertFalse(ToolDockState.decode(saved.get()).bottomRightVisible);
                named(frame,"workspace.stripe.monitor",JButton.class).doClick(); frame.validate();
                assertTrue(named(frame,"monitor.dock",JPanel.class).isShowing()); assertFalse(fixture.files.isShowing());
                named(frame,"workspace.stripe.files",JButton.class).doClick(); frame.validate();
                assertTrue(fixture.files.isShowing()); assertTrue(fixture.editor.isShowing());
                assertTrue(named(frame,"workspace.stripe.monitor",JButton.class).isSelected());
                assertTrue(named(frame,"workspace.stripe.files",JButton.class).isSelected());
                named(frame,"workspace.maximizeTool",JButton.class).doClick(); frame.validate();
                assertFalse(fixture.files.isShowing()); assertTrue(fixture.editor.isShowing());
                named(frame,"workspace.stripe.monitor",JButton.class).doClick(); frame.validate();
                assertTrue(fixture.files.isShowing()); assertTrue(fixture.editor.isShowing());
                assertTrue(named(frame,"monitor.dock",JPanel.class).isShowing());
                assertEquals("unsaved plugin text",fixture.editor.getText());
                assertEquals(left.getHeight(),right.getHeight());
                try {
                    var output=java.nio.file.Path.of("target/review/independent-stripes-"+theme.name()+".png");
                    java.nio.file.Files.createDirectories(output.getParent());
                    var image=new java.awt.image.BufferedImage(frame.getWidth(),frame.getHeight(),java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var g=image.createGraphics(); frame.paint(g);g.dispose();javax.imageio.ImageIO.write(image,"png",output.toFile());
                }catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
            }).get(15,TimeUnit.SECONDS);
        } finally { SwingExecutors.runOnEdtAsync(workbench::close).get(10,TimeUnit.SECONDS); }
    }

    @org.junit.jupiter.api.Test
    void noticesRestoreTheCorrectSessionAndRevealItsPluginFilesOrTerminal() throws Exception {
        Fixture first = fixture(false);
        Fixture second = fixture(true);
        SwingExecutors.runOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> fail("never connect"), items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {}, (item, reply) -> {}, (tab, reply) -> {});
            try (var workbench = new SwingWorkbench(actions, Map.of())) {
                workbench.addTab("one", "same", first.view, noop);
                workbench.addTab("two", "same", second.view, noop);
                workbench.selectTab("one");
                workbench.show();
                first.view.selectPage(3, true);
                var turn = java.util.UUID.randomUUID();
                first.editor.putClientProperty("jlshell.focusNotification", (java.util.function.Predicate<java.util.UUID>) turn::equals);
                workbench.selectTab("two");
                second.view.selectPage(4, true);
                workbench.frame().validate();
                assertTrue(second.editor.isShowing());
                assertFalse(workbench.focusNotification(new RecentApplicationLogs.Plugin("two", "test.editor", turn), id -> id));
                assertTrue(workbench.focusNotification(new RecentApplicationLogs.Plugin("one", "test.editor", turn), id -> id));
                workbench.frame().validate();
                assertTrue(first.editor.isShowing());
                assertFalse(second.editor.isShowing());
                named(workbench.frame(), "workspace.maximizeTool", JButton.class).doClick();
                assertFalse(first.view.isShowing());
                assertTrue(workbench.focusNotification(new RecentApplicationLogs.Connection("p", "one"), id -> id));
                workbench.frame().validate();
                assertTrue(first.view.isShowing());
                second.view.toolComponent("files");
                assertTrue(workbench.focusNotification(new RecentApplicationLogs.Transfer("two"), id -> id));
                workbench.frame().validate();
                assertTrue(second.files.isShowing());
            }
        }).get(15, TimeUnit.SECONDS);
    }

    private static void captureDrag(JFrame frame,String name) {
        try{
            var image=new java.awt.image.BufferedImage(frame.getWidth(),frame.getHeight(),java.awt.image.BufferedImage.TYPE_INT_RGB);
            var g=image.createGraphics();frame.paint(g);
            for(Window window:frame.getOwnedWindows())if(window.isShowing()&&window.getName()!=null&&window.getName().startsWith("workspace.toolDrag")){
                var child=(Graphics2D)g.create();child.translate(window.getX()-frame.getX(),window.getY()-frame.getY());window.paint(child);child.dispose();
            }
            g.dispose();var path=java.nio.file.Path.of("target/review/"+name+".png");java.nio.file.Files.createDirectories(path.getParent());
            javax.imageio.ImageIO.write(image,"png",path.toFile());
        }catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
    }

    private static JList<com.jlshell.ui.swing.idea.IdeaListPopup.Row> popupList(JFrame frame) {
        return (JList<com.jlshell.ui.swing.idea.IdeaListPopup.Row>) java.util.Arrays.stream(frame.getOwnedWindows())
                .filter(Window::isShowing).flatMap(window -> descendants(window).stream())
                .filter(JList.class::isInstance).findFirst().orElseThrow();
    }

    private static void clickRow(JList<?> list, int index) {
        Rectangle cell = list.getCellBounds(index, index);
        list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_RELEASED,
                System.currentTimeMillis(), 0, cell.x + 5, cell.y + cell.height / 2, 1, false, java.awt.event.MouseEvent.BUTTON1));
    }

    private record Fixture(SwingSessionView view, JTextArea editor, JPanel files, WorkspaceTabs model) {}

    private static Fixture fixture(boolean extraPlugin) throws Exception { return fixture(extraPlugin, true); }

    private static Fixture fixture(boolean extraPlugin, boolean hasPlugin) throws Exception {
        JTextArea editor = SwingExecutors.supplyOnEdtAsync(JTextArea::new).get(10, TimeUnit.SECONDS);
        var model = UiThread.supplyAsync(() -> {
            var tabs = new WorkspaceTabs();
            tabs.add(new WorkspacePage("Terminal")); tabs.add(new WorkspacePage("Files")); tabs.add(new WorkspacePage("Plugins"));
            if (extraPlugin) tabs.add(new WorkspacePage("Other plugin"));
            var plugin = new WorkspacePage("Custom plugin");
            plugin.getProperties().put("pluginId", "test.editor");
            plugin.getProperties().put(PluginsTabView.NATIVE_VIEW, (java.util.function.Supplier<JComponent>) () -> editor);
            if (hasPlugin) tabs.add(plugin);
            return tabs;
        }).get(10, TimeUnit.SECONDS);
        var fixture = SwingExecutors.supplyOnEdtAsync(() -> {
            var view = new SwingSessionView(model, null, "Monitor", null, "Settings", new I18nService(Locale.ENGLISH));
            var files = new JPanel();
            ((JPanel) view.rightToolWindow()).add(files, "files"); // 文件网络 I/O 与工作台布局独立。
            return new Fixture(view, editor, files, model);
        }).get(10, TimeUnit.SECONDS);
        UiThread.supplyAsync(() -> { fixture.view.publishPages(); return null; }).get(10, TimeUnit.SECONDS);
        SwingExecutors.runOnEdtAsync(() -> {}).get(10, TimeUnit.SECONDS);
        return fixture;
    }

    private static <T extends Component> T named(Container parent, String name, Class<T> type) {
        return descendants(parent).stream().filter(type::isInstance).map(type::cast)
                .filter(component -> name.equals(component.getName())).findFirst().orElseThrow();
    }
    private static List<Component> descendants(Container parent) {
        var result = new java.util.ArrayList<Component>();
        for (Component child : parent.getComponents()) {
            result.add(child);
            if (child instanceof Container container) result.addAll(descendants(container));
        }
        return result;
    }
}
