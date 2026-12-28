package com.jlshell.ui.swing;

import com.jlshell.plugin.loader.store.WorkbenchOptions;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.model.WorkspacePage;
import com.jlshell.ui.model.WorkspaceTabs;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import javax.swing.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

class ProgramTabTest {
    @SuppressWarnings("unchecked")
    private static BiConsumer<String, JComponent> commands(JComponent root) {
        return (BiConsumer<String, JComponent>) root.getClientProperty("jlshell.workspace.tabs.v1");
    }

    @Test void commandsAreScopedToAnInstallationAndRespectCloseVeto() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var root = new JPanel();
            var pages = new ArrayList<ProgramTab>();
            var item = new JPanel();
            var allow = new AtomicBoolean();
            item.putClientProperty("jlshell.tab.close", (BooleanSupplier) allow::get);
            item.putClientProperty("jlshell.tab.title", "<html>table");
            var group = new ProgramTab.Group("db", root, "Data", null, pages::add,
                    ProgramTab::activated, pages::remove, page -> {});
            group.attach();
            group.reveal();
            assertSame(root, pages.getFirst().content);
            var api = commands(root);
            api.accept("open", item);
            api.accept("open", item);
            assertEquals(1, pages.size());
            assertFalse(pages.getFirst().getText().startsWith("<html>"));
            assertSame(item, root.getClientProperty("jlshell.workspace.active.v1"));
            pages.getFirst().requestClose();
            assertEquals(1, pages.size());
            allow.set(true);
            pages.getFirst().requestClose();
            assertTrue(pages.isEmpty());
            assertNull(root.getClientProperty("jlshell.workspace.active.v1"));
            var foreign = new JPanel();
            new JPanel().add(foreign);
            api.accept("open", foreign);
            assertTrue(pages.isEmpty());
            api.accept("open", item);
            allow.set(false);
            api.accept("remove", item);
            assertTrue(pages.isEmpty());
            group.close();
            api.accept("open", item);
            assertTrue(pages.isEmpty());
        }).get(10, TimeUnit.SECONDS);
    }

    @Test void restoringOnlySelectsOnRevealAndRemovesTitleListenerOnClose() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var root = new JPanel();
            var pages = new ArrayList<ProgramTab>();
            var renamed = new ArrayList<String>();
            var group = new ProgramTab.Group("db", root, "Data", null, pages::add,
                    ProgramTab::activated, pages::remove, page -> renamed.add(page.getText()));
            group.attach();
            var item = new JPanel();
            item.putClientProperty("jlshell.tab.restoring", true);
            item.putClientProperty("jlshell.tab.restoreActive", true);
            item.putClientProperty("jlshell.tab.restoreId", "tab-1");
            commands(root).accept("open", item);
            assertNull(root.getClientProperty(ProgramTab.Group.ACTIVE));
            var page = pages.getFirst();
            assertEquals("db", page.programId());
            assertEquals("tab-1", page.restoreId());
            group.reveal();
            assertSame(item, root.getClientProperty(ProgramTab.Group.ACTIVE));
            item.putClientProperty("jlshell.tab.title", "task\n1");
            assertEquals("task 1", page.getText());
            page.requestClose();
            item.putClientProperty("jlshell.tab.title", "closed");
            assertEquals(List.of("task 1"), renamed);
            group.close();
        }).get(10, TimeUnit.SECONDS);
    }

    @Test @EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
    void sharedHeadersAndSplitsPreservePluginAndTerminalPages() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            var model = new WorkspaceTabs();
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> fail("No SSH connection expected"), items -> {}, project -> {}, folders -> {},
                    tab -> model.select((WorkspacePage) tab), (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
            try (var view = new SwingWorkbench(actions, Map.of())) {
                model.selectionProperty().subscribe(page -> view.selectTab(page, false));
                view.setWelcomeTools(List.of(new SwingWorkbench.ProgramTool("example", "Database",
                        new WorkbenchOptions("database", 100, true, false), noop)));
                var shellTab = new WorkspacePage("Terminal");
                var terminal = new JTextArea("Terminal");
                view.addTab(shellTab, "Terminal", terminal, () -> fail("Terminal closed"));
                model.add(shellTab);
                var navigation = new JTree();
                var welcome = new JPanel();
                welcome.putClientProperty("jlshell.workspace.tabs.v1", true);
                view.addProgramWorkspace("example", "Database", welcome, navigation, model::add, model::remove);
                view.show();
                assertTrue(welcome.isShowing());
                assertTrue(navigation.isShowing());
                var api = commands(welcome);
                var table = new JTable(3, 4);
                var icon = new WorkbenchIcon(WorkbenchIcon.Kind.DATABASE);
                table.putClientProperty("jlshell.tab.title", "orders");
                table.putClientProperty("jlshell.tab.icon", icon);
                table.putClientProperty("jlshell.tab.tooltip", "demo · orders");
                api.accept("open", table);
                var tableTab = model.selected();
                var sql = new JTextArea("SELECT * FROM orders");
                api.accept("open", sql);
                var sqlTab = model.selected();
                assertNull(welcome.getParent());
                assertEquals(3, model.pages().size());
                assertSame(group(terminal), group(table));
                assertSame(group(terminal), group(sql));
                assertSame(sql, welcome.getClientProperty("jlshell.workspace.active.v1"));
                view.splitTab(tableTab, JSplitPane.HORIZONTAL_SPLIT);
                view.frame().validate();
                assertSame(table, welcome.getClientProperty("jlshell.workspace.active.v1"));
                assertNotSame(group(terminal), group(table));
                assertEquals("orders", group(table).getTitleAt(0));
                assertSame(icon, group(table).getIconAt(0));
                assertEquals("demo · orders", group(table).getToolTipTextAt(0));
                view.selectTab(shellTab);
                assertTrue(table.isShowing());
                assertTrue(terminal.isShowing());
                api.accept("open", sql);
                assertSame(sqlTab, model.selected());
                assertTrue(sql.isShowing());
                assertTrue(table.isShowing());
                assertSame(sql, welcome.getClientProperty("jlshell.workspace.active.v1"));
                view.applyTheme(AppTheme.LIGHT, "#3574f0", "SansSerif", 13);
                view.unsplitTab(sqlTab, true);
                assertSame(group(sql), group(table));
                assertSame(group(sql), group(terminal));
                view.reorderTabs(List.of(tableTab, sqlTab, shellTab));
                assertSame(icon, group(table).getIconAt(0));
                assertEquals("demo · orders", group(table).getToolTipTextAt(0));
                assertTrue(view.removeProgramWorkspace("example"));
                assertEquals(List.of(shellTab), model.pages());
                assertNull(table.getParent());
                assertNull(sql.getParent());
                assertTrue(terminal.isShowing());
                api.accept("open", sql);
                assertEquals(1, group(terminal).getTabCount());
            }
        }).get(15, TimeUnit.SECONDS);
    }

    private static JTabbedPane group(JComponent component) {
        return (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, component);
    }
}
