package com.jlshell.app;

import com.jlshell.core.model.*;
import com.jlshell.core.service.*;
import com.jlshell.core.session.SshSession;
import com.jlshell.data.entity.AuthenticationType;
import com.jlshell.sftp.service.SftpService;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.*;
import com.jlshell.terminal.support.*;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.service.ConnectionProfileService;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.support.UiThread;
import com.jlshell.ui.swing.*;
import com.jlshell.ui.theme.*;
import com.jlshell.ui.view.SessionWorkspaceTab;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.swing.SwingUtilities;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 使用真实 SSH 会话 UI 初始化路径，SSH/文件服务在测试中替代，不访问远端或用户凭据。 */
@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class SshWorkspaceUiSmokeTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path filesHome;
    @BeforeAll
    static void toolkit() throws Exception {
    }

    private static java.awt.Component named(java.awt.Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof java.awt.Container container) for (java.awt.Component child : container.getComponents()) {
            var found = named(child, name); if (found != null) return found;
        }
        return null;
    }

    private static void snapshot(SwingWorkbench workbench) {
        String path = System.getProperty("jlshell.ui.snapshot");
        snapshot(workbench, path);
    }

    private static void snapshot(SwingWorkbench workbench, String path) {
        if (path == null) return;
        var root = workbench.frame().getRootPane();
        var image = new java.awt.image.BufferedImage(root.getWidth(), root.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            root.printAll(graphics);
            java.nio.file.Path target = java.nio.file.Path.of(path);
            java.nio.file.Files.createDirectories(target.getParent());
            javax.imageio.ImageIO.write(image, "png", target.toFile());
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        finally { graphics.dispose(); }
    }

    @Test
    void showsSshTerminalInMainWorkspaceWhileAuxiliaryPagesChange() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SwingExecutors.runOnEdtAsync(() -> SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13))
                .get(10, TimeUnit.SECONDS);
        var settings = mock(AppSettingsService.class);
        when(settings.get(anyString())).thenReturn(Optional.empty());
        when(settings.get(anyString(), anyString())).thenAnswer(call -> call.getArgument(1));
        var fonts = mock(FontProfileService.class);
        var font = new FontProfile("Monospaced", 13, false, 1);
        when(fonts.activeProfile()).thenReturn(font);
        when(fonts.listAvailableProfiles()).thenReturn(List.of(font));
        var registry = mock(ColorSchemeRegistry.class);
        when(registry.findByName(anyString())).thenReturn(Optional.empty());
        ThemeService theme = UiThread.supplyAsync(() -> new ThemeService(settings, registry, executor)).get(10, TimeUnit.SECONDS);
        var session = mock(SshSession.class);
        SessionId sessionId = SessionId.randomId();
        when(session.sessionId()).thenReturn(sessionId);
        when(session.displayName()).thenReturn("SSH UI fixture");
        when(session.target()).thenReturn(new ConnectionTarget("192.0.2.1", 22, "fixture", null, null));
        when(session.state()).thenReturn(SessionState.CONNECTED);
        when(session.connectedAt()).thenReturn(Instant.now());
        AtomicInteger detailRequests = new AtomicInteger();
        when(session.execute(any())).thenAnswer(call -> {
            CommandRequest request = call.getArgument(0);
            boolean summary = request.command().contains("JL_CPU");
            if (request.command().contains("lscpu")) detailRequests.incrementAndGet();
            String output = summary ? "JL_OS\tDebian GNU/Linux 13\nJL_HOST\tsrv-fixture\nJL_KERNEL\tLinux 6.12\n"
                    + "JL_CPU\t10000\t5000\t1.84\t8\nJL_MEM\t13529146982\t3221225472\n"
                    + "JL_DISK\t121332826112\t25769803776\t23\nJL_NET\teth0\t192.0.2.1\t1000000\t500000\n"
                    + "JL_TIME\t1791968400\tCST\t+0800\n" : "Load average: 0.42 0.53 0.61\nCPU(s): 8\nModel name: Fixture CPU\n---PROCESSES---\n42 root 12.5 3.1 1024 /usr/bin/java fixture\n";
            return CompletableFuture.completedFuture(new CommandResult(request.command(), 0, output, "", Duration.ZERO));
        });
        var widget = SwingExecutors.supplyOnEdtAsync(() -> JlshellJediTermWidget.create(120, 40,
                new JlshellSettingsProvider(font, TerminalColorScheme.dark()), key -> key)).get(10, TimeUnit.SECONDS);
        var handle = mock(TerminalViewHandle.class);
        when(handle.encodingName()).thenReturn("UTF-8");
        when(handle.component()).thenReturn(widget);
        when(handle.currentDirectory()).thenReturn("");
        when(handle.onDirectoryChanged(any())).thenReturn(com.jlshell.plugin.api.lifecycle.Registration.noop());
        when(handle.closeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        var factory = mock(TerminalViewFactory.class);
        when(factory.createTerminalView(eq(session), any())).thenReturn(CompletableFuture.completedFuture(handle));
        var sessions = mock(SessionManager.class);
        when(sessions.closeSession(sessionId)).thenReturn(CompletableFuture.completedFuture(null));
        var profile = new ConnectionProfile("fixture", "SSH UI fixture", "192.0.2.1", 22, "fixture",
                AuthenticationType.PASSWORD, HostKeyVerificationMode.STRICT, null, null, false, null,
                ConnectionType.SSH, "fixture-folder", null);
        var i18n = new I18nService(Locale.SIMPLIFIED_CHINESE);
        var plugins = mock(com.jlshell.plugin.loader.PluginManager.class);
        var pluginInstance = mock(com.jlshell.plugin.api.JlShellPlugin.class);
        when(pluginInstance.displayName(any())).thenReturn("系统监控");
        when(pluginInstance.description(any())).thenReturn("实时 CPU、内存、网络和磁盘监控，支持趋势图和详细资源信息，窄栏内也应完整换行显示。");
        var descriptor = new com.jlshell.plugin.loader.PluginDescriptor("fixture", "Monitor", "1", "Fixture", "", true,
                null, null, null, null, pluginInstance);
        when(plugins.getAvailablePlugins()).thenReturn(List.of(descriptor));
        when(plugins.catalogRevisionProperty()).thenReturn(com.jlshell.plugin.api.ui.ObservableValue.constant(0L));
        when(plugins.themeNameProperty()).thenReturn(new com.jlshell.core.support.MutableValue<>("Dark"));
        when(plugins.localeProperty()).thenReturn(new com.jlshell.core.support.MutableValue<>(Locale.SIMPLIFIED_CHINESE));
        when(plugins.registryForSession(anyString())).thenReturn(new com.jlshell.plugin.loader.CapabilityRegistryImpl());
        AtomicInteger nativeCloses = new AtomicInteger();
        doAnswer(call -> {
            com.jlshell.plugin.api.PluginContext pluginContext = call.getArgument(1);
            assertTrue(pluginContext.supportsSwingViews());
            pluginContext.openSwingTab("系统监控", () -> new NativePluginFixture(nativeCloses));
            return null;
        }).when(plugins).activatePlugin(anyString(), any(), any());
        SftpService filesService = mock(SftpService.class);
        when(filesService.listDirectory(eq(session), anyString())).thenReturn(CompletableFuture.completedFuture(
                new com.jlshell.sftp.model.RemoteDirectoryListing("/home/fixture", List.of())));
        SessionWorkspaceTab source = UiThread.supplyAsync(() -> new SessionWorkspaceTab(profile, "fixture", session,
                sessions, mock(ConnectionProfileService.class), factory, fonts, settings, filesService,
                i18n, theme, plugins, null, null, null, null, null, () -> {})).get(10, TimeUnit.SECONDS);
        var nativeView = UiThread.supplyAsync(() -> SwingSessionView.create(source, theme, i18n))
                .get(10, TimeUnit.SECONDS).get(10, TimeUnit.SECONDS);
        SwingWorkbench workbench = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            Runnable noop = () -> {};
            var actions = new SwingWorkbench.Actions(noop, noop, noop, noop, noop, noop, noop, noop, noop,
                    connection -> {}, items -> {}, project -> {}, folders -> {}, tab -> {},
                    (tab, position) -> {}, (items, folder) -> {},
                    (item, reply) -> reply.accept(List.of()), (tab, reply) -> reply.accept(List.of()));
            var texts = SwingWorkbench.TEXT_KEYS.stream().collect(java.util.stream.Collectors.toMap(key -> key, i18n::get));
            var view = new SwingWorkbench(actions, texts);
            view.updateConnections(List.of(new com.jlshell.ui.model.FolderProfile("fixture-folder", "开发环境", null, null, 0)),
                    List.of(profile), java.util.Set.of());
            view.frame().setSize(1100, 800);
            view.addTab(source, "SSH UI fixture", nativeView, noop);
            view.show();
            return view;
        }).get(10, TimeUnit.SECONDS);
        try {
            UiThread.supplyAsync(source::initialize).get(10, TimeUnit.SECONDS).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                workbench.frame().validate();
                widget.getTerminal().writeCharacters("SSH TERMINAL VISIBLE");
                assertTrue(widget.isShowing());
                assertTrue(widget.getWidth() > 500 && widget.getHeight() > 100, () -> widget.getSize().toString());
                var rightSplit = (javax.swing.JSplitPane) named(workbench.frame(), "workspace.rightSplit");
                assertNull(rightSplit.getRightComponent(), "Unopened tools must not create an empty right pane");
                assertEquals(0, rightSplit.getDividerSize());
                assertFalse(rightSplit.isEnabled(), "Collapsed right dock must not be draggable");
                snapshot(workbench);
                assertTrue(SwingUtilities.isDescendingFrom(widget, nativeView));
                assertFalse(SwingUtilities.isDescendingFrom(widget, nativeView.toolWindow()));
                assertNotNull(named(nativeView.toolWindow(), "monitor.native"));
                NativeSettingsProbe.assertNative(nativeView.toolWindow());
                workbench.toggleToolWindow();
                assertTrue(widget.isShowing());
                workbench.toggleToolWindow();
                assertTrue(widget.isShowing());
            }).get(10, TimeUnit.SECONDS);
            for (int i = 0; i < 100; i++) {
                boolean ready = SwingExecutors.supplyOnEdtAsync(() -> ((javax.swing.JLabel) named(workbench.frame(), "monitor.host")).getText().contains("srv-fixture")).get(10, TimeUnit.SECONDS);
                if (ready) break;
                Thread.sleep(50);
            }
            int defaultDivider = SwingExecutors.supplyOnEdtAsync(() -> {
                var monitorTitle = (javax.swing.JLabel) named(workbench.frame(), "workspace.bottomLeftToolTitle");
                var host = named(workbench.frame(), "monitor.host");
                assertTrue(monitorTitle.getToolTipText().contains("SSH UI fixture"));
                var hostCenter = SwingUtilities.convertPoint(host, 0, host.getHeight() / 2, monitorTitle);
                assertTrue(Math.abs(hostCenter.y - monitorTitle.getHeight() / 2) <= 3,
                        "The monitor summary should be on the same row as the dock title");
                var split = (javax.swing.JSplitPane) named(workbench.frame(), "workspace.verticalSplit");
                assertTrue(split.getBottomComponent().getHeight() <= 180, "Monitor must default to a compact dock");
                snapshot(workbench, "../ui/target/review/server-monitor-workspace-default.png");
                int previous = split.getDividerLocation();
                split.setDividerLocation(split.getMaximumDividerLocation());
                workbench.frame().validate();
                return previous;
            }).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                workbench.frame().validate();
                var dock = named(workbench.frame(), "monitor.dock");
                assertTrue(dock.getHeight() >= 96, "Dragging must respect the minimum dock height");
                for (String type : List.of("cpu", "mem", "ip", "disk")) {
                    var tile = (javax.swing.JComponent) named(nativeView.toolWindow(), "monitor." + type);
                    assertEquals(false, tile.getClientProperty("monitor.chartsVisible"));
                    for (var label : NativeSettingsProbe.all(tile, javax.swing.JLabel.class))
                        assertTrue(label.getHeight() >= label.getFontMetrics(label.getFont()).getHeight(), "Minimum-height monitor must not clip text");
                }
                assertTrue(NativeSettingsProbe.all(nativeView.toolWindow(), javax.swing.JScrollPane.class).stream()
                        .noneMatch(scroll -> scroll.getVerticalScrollBar().isVisible()), "Minimum dock should fit without a scrollbar");
                snapshot(workbench, "../ui/target/review/server-monitor-workspace-minimum.png");
                ((javax.swing.JSplitPane) named(workbench.frame(), "workspace.verticalSplit")).setDividerLocation(defaultDivider);
                workbench.frame().validate();
            }).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                assertTrue(((javax.swing.JLabel) named(workbench.frame(), "monitor.host")).getText().contains("srv-fixture"));
                ((javax.swing.JButton) named(nativeView.toolWindow(), "monitor.cpu")).doClick();
            }).get(10, TimeUnit.SECONDS);
            for (int attempt = 0; attempt < 100; attempt++) {
                boolean ready = SwingExecutors.supplyOnEdtAsync(() -> java.util.Arrays.stream(workbench.frame().getOwnedWindows())
                        .anyMatch(window -> window.isShowing() && named(window, "monitor.processes") != null)).get(10, TimeUnit.SECONDS);
                if (ready) break;
                Thread.sleep(25);
            }
            SwingExecutors.runOnEdtAsync(() -> {
                assertTrue(detailRequests.get() > 0, "Native detail actions must reuse SSH detail commands");
                var popup = java.util.Arrays.stream(workbench.frame().getOwnedWindows()).filter(java.awt.Window::isShowing)
                        .map(window -> named(window, "monitor.details")).filter(java.util.Objects::nonNull).findFirst().orElseThrow();
                var table = (javax.swing.JTable) named(popup, "monitor.processes");
                assertEquals(1, table.getRowCount());
                assertEquals("42", table.getValueAt(0, 0));
                assertEquals("1 MB", table.getValueAt(0, 4));
                assertEquals("/usr/bin/java fixture", table.getValueAt(0, 5));
                var surface = ((javax.swing.RootPaneContainer) SwingUtilities.getWindowAncestor(popup)).getContentPane();
                var image = new java.awt.image.BufferedImage(surface.getWidth()*2, surface.getHeight()*2, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                var graphics = image.createGraphics(); graphics.scale(2,2); surface.printAll(graphics); graphics.dispose();
                try { javax.imageio.ImageIO.write(image,"png",java.nio.file.Path.of("../ui/target/review/server-monitor-cpu-details.png").toFile()); }
                catch(java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
                ((javax.swing.JButton) named(popup, "monitor.closeDetails")).doClick();
                assertFalse(popup.isShowing());
            }).get(10, TimeUnit.SECONDS);
            String previousHome = System.getProperty("user.home");
            try {
                System.setProperty("user.home", filesHome.toString());
                UiThread.supplyAsync(() -> { source.getInnerTabPane().select(source.getInnerTabPane().pages().get(1)); return null; }).get(10, TimeUnit.SECONDS);
                SwingExecutors.runOnEdtAsync(() -> {
                    var files = named(workbench.frame(), "sftp.browser");
                    assertNotNull(files, "File rail must open the native browser");
                    assertTrue(files.isShowing());
                    var rightSplit = (javax.swing.JSplitPane) named(workbench.frame(), "workspace.rightSplit");
                    assertNotNull(rightSplit.getRightComponent(), "Opening files must mount the resizable right pane");
                    assertEquals(4, rightSplit.getDividerSize());
                    assertTrue(rightSplit.isEnabled());
                    NativeSettingsProbe.assertNative(files);
                    assertTrue(widget.isShowing());
                    workbench.frame().validate();
                }).get(10, TimeUnit.SECONDS);
                for (int attempt = 0; attempt < 100; attempt++) {
                    boolean ready = SwingExecutors.supplyOnEdtAsync(() -> {
                        workbench.frame().validate();
                        var files = named(workbench.frame(), "sftp.browser");
                        return files != null && files.getWidth() > 250 && files.getHeight() > 250;
                    }).get(10, TimeUnit.SECONDS);
                    if (ready) break;
                    Thread.sleep(25);
                }
                SwingExecutors.runOnEdtAsync(() -> {
                    var files = named(workbench.frame(), "sftp.browser");
                    assertTrue(files.getWidth() > 250 && files.getHeight() > 250, "Native files must receive real layout bounds");
                    snapshot(workbench, "../ui/target/review/sftp-workspace-dark.png");
                }).get(10, TimeUnit.SECONDS);
            } finally { System.setProperty("user.home", previousHome); }
            UiThread.supplyAsync(() -> { source.getInnerTabPane().select(source.getInnerTabPane().pages().get(2)); return null; }).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> workbench.frame().validate()).get(10, TimeUnit.SECONDS);
            int pluginDockWidth = SwingExecutors.supplyOnEdtAsync(() ->
                    named(workbench.frame(), "right.toolWindow").getWidth()).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                var list = named(workbench.frame(), "session.plugins"); assertNotNull(list);
                NativeSettingsProbe.assertNative(list);
                var card = named(list, "plugin.session:fixture");
                assertTrue(card.getWidth() <= list.getWidth()); assertTrue(card.getHeight() >= 130);
                snapshot(workbench, "../ui/target/review/plugins-sidebar-dark.png");
                ((javax.swing.JToggleButton)named(list, "plugin-pin-session:fixture")).doClick();
            }).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
            verify(settings).set("ui.pluginSidebar.pinned.session:fixture", "true");
            SwingExecutors.runOnEdtAsync(() -> {
                var shortcut = named(workbench.frame(), "workspace.stripe.plugin:session:fixture");
                assertNotNull(shortcut,"Pinning a plugin must add its own rail icon before it is opened");
                assertEquals("系统监控",((javax.swing.AbstractButton)shortcut).getToolTipText());
                assertEquals(pluginDockWidth, named(workbench.frame(), "right.toolWindow").getWidth(),
                        "Pinning must preserve the current dock width");
                snapshot(workbench);
                ((javax.swing.AbstractButton)shortcut).doClick();
            }).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10, TimeUnit.SECONDS);
            for (int attempt = 0; attempt < 100; attempt++) {
                boolean attached = SwingExecutors.supplyOnEdtAsync(() ->
                        named(workbench.frame(), "fixture.native.plugin") != null).get(10, TimeUnit.SECONDS);
                if (attached) break;
                Thread.sleep(25);
            }
            SwingExecutors.runOnEdtAsync(() -> {
                var page = named(workbench.frame(), "fixture.native.plugin"); assertNotNull(page);
                NativeSettingsProbe.assertNative(page);
                ((javax.swing.AbstractButton) named(workbench.frame(), "workspace.stripe.plugin:session:fixture")).doClick();
                var rightSplit = (javax.swing.JSplitPane) named(workbench.frame(), "workspace.rightSplit");
                assertNull(rightSplit.getRightComponent(), "Closing the active tool must remove its splitter pane");
                assertEquals(0, rightSplit.getDividerSize());
                assertFalse(rightSplit.isEnabled());
                workbench.frame().setSize(1140, 800);
                workbench.frame().validate();
            }).get(10, TimeUnit.SECONDS);
            assertTrue(UiThread.supplyAsync(() -> source.getInnerTabPane().pages().stream()
                    .anyMatch(tab -> "session:fixture".equals(tab.getProperties().get("pluginId")))).get(10, TimeUnit.SECONDS));
            SwingExecutors.runOnEdtAsync(() -> {
                var rightSplit = (javax.swing.JSplitPane) named(workbench.frame(), "workspace.rightSplit");
                assertNull(rightSplit.getRightComponent(), "Resizing while tools are closed must not restore an empty sidebar");
                assertEquals(0, rightSplit.getDividerSize());
            }).get(10, TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> { source.getInnerTabPane().select(source.getInnerTabPane().pages().get(2)); return null; }).get(10,TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> ((javax.swing.JToggleButton)named(workbench.frame(), "plugin-pin-session:fixture")).doClick()).get(10,TimeUnit.SECONDS);
            UiThread.supplyAsync(() -> null).get(10,TimeUnit.SECONDS);
            verify(settings).set("ui.pluginSidebar.pinned.session:fixture", "false");
            assertTrue(UiThread.supplyAsync(() -> {
                return source.pinnedShortcuts().get().isEmpty();
            }).get(10, TimeUnit.SECONDS));
            SwingExecutors.runOnEdtAsync(() -> {
                var frame = workbench.frame();
                var stripe = (javax.swing.JButton) named(frame, "workspace.stripe.plugin:session:fixture");
                assertNotNull(stripe, "An opened plugin remains a tool even after its pinned shortcut is removed");
                var tab = source.getInnerTabPane().pages().stream()
                        .filter(page -> "session:fixture".equals(page.getProperties().get("pluginId"))).findFirst().orElseThrow();
                var icon = tab.getProperties().get(com.jlshell.ui.view.PluginsTabView.TOOL_ICON);
                assertNotNull(icon);
                assertSame(icon, stripe.getIcon());
                stripe.doClick();
                frame.validate();
                assertSame(icon, ((javax.swing.JLabel) named(frame, "workspace.rightToolTitle")).getIcon());
                var close = (javax.swing.JButton) named(frame, "workspace.closeTool.RIGHT");
                var minimize = named(frame, "workspace.hideRightTool");
                assertTrue(close.isShowing());
                assertSame(minimize.getParent(), close.getParent());
                assertTrue(close.getX() > minimize.getX());
                assertNull(named(frame, "plugin.page.close"));
                close.doClick();
                assertFalse(source.getInnerTabPane().pages().contains(tab));
            }).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> {
                assertNull(named(workbench.frame(), "workspace.stripe.plugin:session:fixture"));
                assertEquals(1, nativeCloses.get());
            }).get(10, TimeUnit.SECONDS);
            AtomicInteger clicks = new AtomicInteger();
            var plugin = SwingExecutors.supplyOnEdtAsync(() -> {
                var button = new javax.swing.JButton("原插件动作"); button.setName("native-fixture-action");
                button.addActionListener(event -> clicks.incrementAndGet());
                var content = new javax.swing.JPanel(); content.add(button);
                var tab = new com.jlshell.ui.model.WorkspacePage("插件页面");
                tab.setContent(() -> content); tab.getProperties().put("pluginId", "session:native-fixture");
                source.getInnerTabPane().add(tab); source.getInnerTabPane().select(tab);
                return tab;
            }).get(10, TimeUnit.SECONDS);
            for (int attempt = 0; attempt < 100; attempt++) {
                boolean attached = SwingExecutors.supplyOnEdtAsync(() -> named(workbench.frame(), "native-fixture-action") != null).get(10, TimeUnit.SECONDS);
                if (attached) break;
                Thread.sleep(25);
            }
            SwingExecutors.runOnEdtAsync(() -> {
                assertTrue(widget.isShowing());
                assertTrue(widget.getTerminalTextBuffer().getScreenLines().contains("SSH TERMINAL VISIBLE"));
                ((javax.swing.JButton) named(workbench.frame(), "native-fixture-action")).doClick();
                source.getInnerTabPane().select(source.getInnerTabPane().pages().get(0));
                source.getInnerTabPane().remove(plugin);
            }).get(10, TimeUnit.SECONDS);
            assertEquals(1, clicks.get());
            SwingExecutors.runOnEdtAsync(() -> {
                assertTrue(widget.isShowing()); nativeView.close(); nativeView.close();
                assertEquals(1,nativeCloses.get(),"Closing the session must not release an already closed native plugin again");
            }).get(10, TimeUnit.SECONDS);
        } finally {
            UiThread.supplyAsync(source::closeWorkspace).get(10, TimeUnit.SECONDS).get(10, TimeUnit.SECONDS);
            SwingExecutors.runOnEdtAsync(() -> { workbench.close(); widget.close(); }).get(10, TimeUnit.SECONDS);
            executor.shutdownNow();

        }
    }
    private static final class NativePluginFixture extends javax.swing.JPanel implements AutoCloseable {
        private final AtomicInteger closes;
        NativePluginFixture(AtomicInteger closes) {
            this.closes = closes; setName("fixture.native.plugin");
            add(new javax.swing.JLabel("Native Swing plugin"));
        }
        public void close() { closes.incrementAndGet(); }
    }

}
