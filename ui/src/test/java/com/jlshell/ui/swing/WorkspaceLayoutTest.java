package com.jlshell.ui.swing;

import com.google.gson.Gson;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.swing.*;
import java.awt.Component;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceLayoutTest {
    private static void tab(JTabbedPane group, String name) {
        var page = new JPanel();
        page.setName(name);
        group.addTab(name, page);
    }

    @Test void nestedSplitsSurviveSerializationAndMissingPagesCollapse() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var first = new JTabbedPane();
            var original = new WorkspaceSplitLayout(first, JTabbedPane::new);
            var second = original.split(first, JSplitPane.HORIZONTAL_SPLIT);
            var third = original.split(second, JSplitPane.VERTICAL_SPLIT);
            tab(first, "a");
            tab(first, "b");
            first.setSelectedIndex(1);
            tab(second, "c");
            tab(third, "d");
            var split = (JSplitPane) original.getComponent(0);
            split.setSize(1_000 + split.getDividerSize(), 500);
            split.setDividerLocation(360);
            var stored = new WorkspaceLayout(original.capture(Component::getName), "b", "db", null);
            var gson = new Gson();
            var restored = gson.fromJson(gson.toJson(stored), WorkspaceLayout.class);
            assertEquals(stored, restored);
            assertEquals(List.of("a", "b", "c", "d"), restored.keys());
            assertEquals("b", restored.root().first().selected());
            assertEquals(.36, restored.root().ratio(), .001);
            assertEquals(JSplitPane.VERTICAL_SPLIT, restored.root().second().orientation());
            var keep = restored.available(Set.of("a", "d"));
            assertEquals("a", keep.first().selected());
            assertEquals("d", keep.second().selected());
            assertNull(restored.available(Set.of()));
            var start = new JTabbedPane();
            var copy = new WorkspaceSplitLayout(start, JTabbedPane::new);
            copy.arrange(start, keep, (group, leaf) -> leaf.tabs().forEach(name -> tab(group, name)));
            assertEquals(List.of("a", "d"), copy.groups().stream().map(g -> g.getTitleAt(0)).toList());
            assertEquals(keep, copy.capture(Component::getName), "Hidden groups must retain divider ratios");
        }).get(10, TimeUnit.SECONDS);
    }

    private static String key(Object id) {
        return id instanceof ProgramTab page ? page.restoreId() : id.toString();
    }

    private static void resume(JComponent root, String key) {
        resume(root, key, false);
    }

    private static void resume(JComponent root, String key, boolean active) {
        var page = new JPanel();
        page.putClientProperty("jlshell.tab.restoreId", key);
        page.putClientProperty("jlshell.tab.restoring", true);
        page.putClientProperty("jlshell.tab.restoreActive", active);
        open(root, page);
        page.putClientProperty("jlshell.tab.restoring", null);
    }

    @SuppressWarnings("unchecked")
    private static void open(JComponent root, JComponent page) {
        var api = (BiConsumer<String, JComponent>) root.getClientProperty(ProgramTab.Group.TABS);
        api.accept("open", page);
    }

    private static SwingWorkbench workbench() {
        SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
        Runnable noop = () -> {};
        var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                connection -> fail("Restoring a layout must not connect"), items -> {}, project -> {},
                folders -> {}, tab -> {}, (tab, position) -> {}, (items, folder) -> {},
                (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
        return new SwingWorkbench(actions, Map.of());
    }

    @Test @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void foregroundTerminalAndBackgroundDatabaseKeepIndependentSelections() throws Exception {
        var root = new JPanel();
        var view = SwingExecutors.supplyOnEdtAsync(WorkspaceLayoutTest::workbench).get(15, TimeUnit.SECONDS);
        try {
            SwingExecutors.runOnEdtAsync(() -> {
                view.addTab("ssh", "Terminal", new JPanel(), () -> {});
                root.putClientProperty(ProgramTab.Group.TABS, true);
                view.addProgramWorkspace("db", "Database", root, new JTree(), page -> {}, page -> {}, false);
                var tree = WorkspaceLayout.Node.group(List.of("table", "ssh", "console"), "ssh");
                view.applyWorkspace(new WorkspaceLayout(tree, "ssh", "db", null), WorkspaceLayoutTest::key);
                resume(root, "console");
                resume(root, "table", true);
            }).get(15, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                for (int i = 0; i < 3; i++) {
                    var stored = view.captureWorkspace(WorkspaceLayoutTest::key);
                    assertEquals(List.of("table", "ssh", "console"), stored.keys());
                    assertEquals("ssh", stored.active());
                    assertTrue(view.revealProgramWorkspace("db"));
                    assertEquals("table", view.captureWorkspace(WorkspaceLayoutTest::key).active());
                    view.selectTab("ssh");
                    view.applyWorkspace(stored, WorkspaceLayoutTest::key);
                }
                view.workspaceViews().keySet().stream().filter(ProgramTab.class::isInstance)
                        .map(ProgramTab.class::cast).forEach(ProgramTab::requestClose);
                var afterClose = view.captureWorkspace(WorkspaceLayoutTest::key);
                assertEquals(List.of("ssh"), afterClose.keys());
                assertEquals("ssh", afterClose.active());
                assertEquals("db", afterClose.navigationProgram());
                view.applyWorkspace(afterClose, WorkspaceLayoutTest::key);
                var reopened = new JPanel();
                reopened.putClientProperty("jlshell.tab.restoreId", "saved");
                open(root, reopened);
                var afterOpen = view.captureWorkspace(WorkspaceLayoutTest::key);
                assertEquals(List.of("ssh", "saved"), afterOpen.keys());
                assertEquals("saved", afterOpen.active());
            }).get(15, TimeUnit.SECONDS);
        } finally {
            SwingExecutors.runOnEdtAsync(view::close).get(10, TimeUnit.SECONDS);
        }
    }

    @Test @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void delayedProgramTabsRestoreAlongsideOfflinePagesWithoutStealingFocus() throws Exception {
        var reference = new AtomicReference<SwingWorkbench>();
        var order = new AtomicReference<List<Object>>();
        var root = new JPanel();
        var tree = WorkspaceLayout.Node.split(JSplitPane.HORIZONTAL_SPLIT, .4,
                WorkspaceLayout.Node.group(List.of("a", "db1"), "a"),
                WorkspaceLayout.Node.group(List.of("db2", "b"), "db2"));
        Runnable noop = () -> {};
        try {
            SwingExecutors.runOnEdtAsync(() -> {
                var view = workbench();
                reference.set(view);
                view.setWorkspaceRestored(order::set);
                view.addTab("b", "B", new JPanel(), noop);
                view.addTab("a", "A", new JPanel(), noop);
                view.applyWorkspace(new WorkspaceLayout(tree, "db2", "db", null), WorkspaceLayoutTest::key);
                root.putClientProperty(ProgramTab.Group.TABS, true);
                root.putClientProperty("jlshell.workspace.restored", false);
                view.addProgramWorkspace("db", "Database", root, new JTree(), page -> {}, page -> {}, false);
                assertTrue(view.workspaceRestoring());
                resume(root, "db2");
                resume(root, "db1");
                root.putClientProperty("jlshell.workspace.restored", true);
            }).get(15, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                var view = reference.get();
                assertFalse(view.workspaceRestoring());
                var captured = view.captureWorkspace(WorkspaceLayoutTest::key);
                assertEquals(List.of("a", "db1", "db2", "b"), captured.keys());
                assertEquals(captured.keys(), order.get().stream().map(WorkspaceLayoutTest::key).toList());
                assertEquals("db2", captured.active());
                assertEquals("db", captured.navigationProgram());
                var active = (ProgramTab) order.get().get(2);
                assertEquals("db", active.programId());
                active.content.putClientProperty("jlshell.tab.title", "renamed");
                var tabs = (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, active.content);
                assertEquals("renamed", tabs.getTitleAt(0));
                assertTrue(view.replaceTab("a", "live", "Live", new JPanel(), noop, ""));
                captured = view.captureWorkspace(WorkspaceLayoutTest::key);
                assertEquals(List.of("live", "db1"), captured.root().first().tabs());
                assertEquals("live", captured.root().first().selected());
                assertEquals("db2", captured.active());
                var write = new CompletableFuture<Void>();
                root.putClientProperty("jlshell.workspace.flushAsync", (Supplier<CompletableFuture<Void>>) () -> write);
                var flushed = view.flushProgramWorkspaces();
                assertFalse(flushed.isDone());
                write.complete(null);
                assertTrue(flushed.isDone());
                var more = WorkspaceLayout.Node.group(List.of("live", "db1", "db2", "b", "db3"), "db3");
                view.applyWorkspace(new WorkspaceLayout(more, "db3", "db", null), WorkspaceLayoutTest::key);
                view.selectTab("b");
                resume(root, "db3");
            }).get(15, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                var captured = reference.get().captureWorkspace(WorkspaceLayoutTest::key);
                assertEquals("b", captured.active());
                assertTrue(captured.keys().contains("db3"));
                var view = reference.get();
                var program = new JPanel();
                var calls = new java.util.concurrent.atomic.AtomicInteger();
                program.putClientProperty("jlshell.workspace.flush", (Runnable) calls::incrementAndGet);
                view.addProgramWorkspace("agent", "Agent", program, new JTree(), page -> {}, page -> {}, false);
                assertNull(view.captureWorkspace(WorkspaceLayoutTest::key).activeProgram());
                view.applyWorkspace(new WorkspaceLayout(captured.root(), "b", null, "agent"), WorkspaceLayoutTest::key);
                var resumed = view.captureWorkspace(WorkspaceLayoutTest::key);
                assertEquals("agent", resumed.activeProgram());
                assertNull(resumed.navigationProgram());
                assertTrue(view.flushProgramWorkspaces().isDone());
                assertEquals(1, calls.get());
            }).get(15, TimeUnit.SECONDS);
        } finally {
            if (reference.get() != null) SwingExecutors.runOnEdtAsync(reference.get()::close).get(10, TimeUnit.SECONDS);
        }
    }
}
