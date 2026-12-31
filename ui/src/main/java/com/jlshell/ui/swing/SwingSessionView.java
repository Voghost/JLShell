package com.jlshell.ui.swing;

import com.jlshell.terminal.model.TerminalHistory;
import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.terminal.support.JlshellJediTermWidget;
import com.jlshell.ui.theme.ThemeService;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.support.UiThread;
import com.jlshell.ui.view.SessionWorkspaceTab;
import com.jlshell.ui.view.TerminalWorkspaceView;
import com.jlshell.ui.view.PluginsTabView;
import com.jlshell.ui.model.WorkspacePage;
import com.jlshell.ui.model.WorkspaceTabs;
import com.jlshell.plugin.api.lifecycle.Registration;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;

/** 原生 Swing 终端、文件、监控与插件页；页面以原生组件延迟创建。 */
public final class SwingSessionView extends JPanel implements NativeTerminalHost, AutoCloseable {
    private final JPanel terminal = new JPanel(new BorderLayout());
    private final JPanel terminalBody = new JPanel(new BorderLayout());
    private final JPanel navigation = new JPanel();
    private final JPanel monitoring = new JPanel(new BorderLayout());
    private final String monitoringTitle;
    private IntConsumer showToolPage = index -> {};
    private Runnable toolPagesChanged = () -> {};

    void setToolPagesChanged(Runnable callback) { toolPagesChanged = callback; }
    private final I18nService i18n;
    private final java.util.Map<WorkspacePage, SwingPluginPage.Prepared> preparedPages = new java.util.IdentityHashMap<>();
    private final java.util.Map<WorkspacePage, SwingPluginPage> pluginPages = new java.util.IdentityHashMap<>();
    private final java.util.Map<WorkspacePage, Registration> contentListeners = new java.util.IdentityHashMap<>();
    private java.util.Map<WorkspacePage, SwingPluginPage.Prepared> nativePrepared = java.util.Map.of();
    private List<WorkspacePage> pageTabs = List.of();
    private List<String> pageTitles = List.of();
    private List<String> pagePluginIds = List.of();
    private final JPanel rightHost = new JPanel(new java.awt.CardLayout());
    private java.util.function.Supplier<SwingSftpBrowser> filesFactory;
    private SwingSftpBrowser files;
    private java.awt.Component fileComponent;
    private TerminalWorkspaceView terminalView;
    private final String terminalSettingsLabel;
    private final WorkspaceTabs model;
    private SwingServerMonitor status;
    private TerminalViewHandle handle;
    private TerminalHistory pastOutput = TerminalHistory.EMPTY;
    private String liveSnapshot = "";
    private TerminalHistory combinedOutput = TerminalHistory.EMPTY;
    private Registration selectionSubscription;
    private com.jlshell.plugin.api.lifecycle.Registration terminalViewSubscription;
    private Registration tabSubscription;
    private final java.util.Map<WorkspacePage, Registration> titleListeners = new java.util.IdentityHashMap<>();
    private boolean closed;
    private String statusName = "", statusAddress = "", connectionState = "connecting";
    private boolean localSession;
    private com.jlshell.core.support.RecentApplicationLogs.Connection notificationTarget;
    private java.time.Instant connectedAt;

    SwingStatusBar.SessionInfo statusInfo() {
        String encoding = handle == null ? "" : handle.encodingName();
        String terminal = encoding;
        if (handle != null && handle.component() instanceof JlshellJediTermWidget widget) {
            var buffer = widget.getTerminalTextBuffer();
            terminal += " · " + buffer.getWidth() + " × " + buffer.getHeight();
        }
        return new SwingStatusBar.SessionInfo(statusName, statusAddress, localSession, connectionState, connectedAt, terminal, encoding);
    }
    SwingStatusBar.TransferItem activeTransfer() {
        String transfer = files == null ? null : files.activeTransferDescription();
        return transfer == null ? null : new SwingStatusBar.TransferItem(statusName + " · " + transfer, files.activeDownload(), true);
    }

    private volatile int selectedPageIndex;
    private boolean followingToolSelection; // 仅由 EDT 访问。
    private record Page(WorkspacePage tab, String title, String pluginId) {}
    private List<PluginsTabView.PinnedShortcut> pinnedShortcuts = List.of();
    private Registration pinnedSubscription;

    /** 配置会话后，在 EDT 延迟创建终端与工具窗口。 */
    public static CompletableFuture<SwingSessionView> create(SessionWorkspaceTab source, ThemeService themes, I18nService i18n) {
        return create(source, themes, i18n, os -> {});
    }

    public static CompletableFuture<SwingSessionView> create(SessionWorkspaceTab source, ThemeService themes,
            I18nService i18n, java.util.function.Consumer<String> systemChanged) {
        WorkspaceTabs model = source.getInnerTabPane();
        var initial = source.getTerminalWorkspaceView();
        var future = SwingExecutors.supplyOnEdtAsync(() -> {
            var view = new SwingSessionView(model, themes, i18n.get("workspace.monitoring"), initial,
                    i18n.get("terminal.appearanceSettings"), i18n, source.getConnectionProfile().summary());
            view.statusName = source.getConnectionProfile().displayName();
            view.localSession = source.getConnectionProfile().connectionType() == com.jlshell.core.model.ConnectionType.LOCAL_SHELL;
            return view;
        });
        NativeTerminalHost host = new NativeTerminalHost() {
            public void attach(TerminalViewHandle handle) { future.thenAccept(view -> view.attach(handle)); }
            public void disconnected(String reason, Runnable reconnect) { future.thenAccept(view -> view.disconnected(reason, reconnect)); }
        };
        source.setReconnectFailureHandler(host::disconnected);
        java.util.function.Consumer<TerminalWorkspaceView> configure = controller -> {
            controller.setNativeTerminalHost(host);
            var files = source.prepareNativeFiles();
            var monitor = SwingServerMonitor.prepare(controller, i18n, systemChanged);
            future.thenAccept(view -> SwingUtilities.invokeLater(() -> {
                view.notificationTarget = new com.jlshell.core.support.RecentApplicationLogs.Connection(
                        source.getConnectionProfile().id(), source.getSessionId());
                view.terminalView = controller; view.installFiles(files); view.installChrome(monitor);
            }));
        };
        configure.accept(initial);
        var terminalSubscription = source.terminalChanges().subscribe(next -> { if (next != null) configure.accept(next); });
        future.thenAccept(view -> {
            view.terminalViewSubscription = terminalSubscription;
            view.selectionSubscription = model.selectionProperty().subscribe(tab -> {
                boolean revealTool = !view.followingToolSelection;
                SwingUtilities.invokeLater(() -> {
                    if (!view.closed && tab != null && model.selected() == tab) {
                        view.selectPage(model.selectedIndex(), revealTool);
                    }
                });
            });
            view.tabSubscription = model.pagesProperty().subscribe(pages -> SwingUtilities.invokeLater(view::publishPages));
            view.pinnedSubscription = source.pinnedShortcuts().subscribe(shortcuts -> com.jlshell.ui.support.UiThread.run(() -> {
                view.pinnedShortcuts = shortcuts; view.publishPages();
            }));
        });
        return future;
    }

    SwingSessionView(WorkspaceTabs model, ThemeService themes, String monitoringTitle,
                     TerminalWorkspaceView terminalView, String terminalSettingsLabel, I18nService i18n) {
        this(model, themes, monitoringTitle, terminalView, terminalSettingsLabel, i18n, "");
    }

    private SwingSessionView(WorkspaceTabs model, ThemeService themes, String monitoringTitle,
                             TerminalWorkspaceView terminalView, String terminalSettingsLabel, I18nService i18n,
                             String statusAddress) {
        super(new BorderLayout());
        this.i18n = i18n;
        this.model = model;
        this.monitoringTitle = monitoringTitle;
        this.terminalView = terminalView;
        this.terminalSettingsLabel = terminalSettingsLabel;

        this.statusAddress = statusAddress;
        terminalBody.add(new SwingLoadingPanel(i18n.get("workspace.connecting"), statusAddress, WorkbenchIcon.Kind.SSH));
        terminal.add(terminalBody, BorderLayout.CENTER);
        // 终端独立于插件卡片；铺满只切换外层布局，不移除或重建终端。
        add(terminal, BorderLayout.CENTER);
        navigation.setLayout(new javax.swing.BoxLayout(navigation, javax.swing.BoxLayout.Y_AXIS));
        navigation.setOpaque(false);
        monitoring.setOpaque(false);
        rightHost.setOpaque(false);
    }

    public SwingSftpBrowser ensureFiles() {
        if(closed) throw new IllegalStateException("Session surface closed");
        if(files==null && filesFactory!=null) { files=filesFactory.get(); rightHost.add(files,"files"); }
        if(files==null) throw new IllegalStateException("File browser unavailable");
        return files;
    }
    void selectPage(int index, boolean reveal) {
        if (closed || index < 0) return;
        selectedPageIndex = index;
        if (index == 1 && files == null && filesFactory != null) {
            files = filesFactory.get();
            rightHost.add(files, "files");
        }
        if (index >= 2 && index < pageTabs.size()) {
            WorkspacePage tab = pageTabs.get(index);
            if (!pluginPages.containsKey(tab)) {
                var prepared = nativePrepared.get(tab);
                if (prepared != null) {
                    var page = prepared.factory().get(); pluginPages.put(tab, page);
                    rightHost.add(page, "plugin-" + System.identityHashCode(tab));
                }
            }
            ((java.awt.CardLayout) rightHost.getLayout()).show(rightHost, "plugin-" + System.identityHashCode(tab));
        } else if (index == 1) ((java.awt.CardLayout) rightHost.getLayout()).show(rightHost, "files");
        for (java.awt.Component item : navigation.getComponents()) {
            if (item instanceof JToggleButton selector) {
                Object target = selector.getClientProperty("jlshell.pageIndex");
                selector.setSelected(target instanceof Integer page && page == index);
            }
        }
        if (reveal) showToolPage.accept(index);
        rightHost.revalidate(); rightHost.repaint();
        navigation.revalidate(); navigation.repaint();
    }

    String toolKey(int index) {
        if (index == 0) return "monitor";
        if (index == 1) return "files";
        if (index == 2) return "plugins";
        return index < pagePluginIds.size() && pagePluginIds.get(index) != null
                ? "plugin:" + pagePluginIds.get(index) : null;
    }

    int toolIndex(String key) {
        if ("monitor".equals(key)) return 0;
        for (int i = 1; i < pageTabs.size(); i++) if (java.util.Objects.equals(key, toolKey(i))) return i;
        return -1;
    }

    com.jlshell.plugin.api.host.HostExtensions.ViewOptions toolOptions(String key) {
        int index=toolIndex(key);
        if(index<0 || index>=pageTabs.size()) return null;
        WorkspacePage tab=pageTabs.get(index);
        if(tab==null) return null;
        Object host=tab.getProperties().get("jlshell.hostExtensions");
        return host instanceof com.jlshell.plugin.loader.ScopedHostExtensions extensions ? extensions.viewOptions() : null;
    }

    String toolTitle(String key) {
        int index = toolIndex(key);
        if (index == 0) return monitoringTitle;
        if (index > 0) return pageTitles.get(index);
        for (var component : navigation.getComponents())
            if (component instanceof JToggleButton button && java.util.Objects.equals(key, button.getClientProperty("jlshell.pluginKey")))
                return java.util.Objects.toString(button.getToolTipText(), "");
        return "";
    }

    Icon pluginToolIcon(String key) {
        int index = toolIndex(key);
        return index >= 3 && pageTabs.get(index).getProperties().get(PluginsTabView.TOOL_ICON) instanceof Icon icon
                ? icon : null;
    }

    private WorkspacePage closableTool(String key) {
        int index = key == null ? -1 : toolIndex(key);
        return index >= 3 && pageTabs.get(index).isClosable() ? pageTabs.get(index) : null;
    }

    boolean canCloseTool(String key) { return closableTool(key) != null; }

    void closeTool(String key) {
        WorkspacePage tab = closableTool(key);
        if (tab == null || !model.pages().contains(tab)) return;
        followingToolSelection = true;
        try { model.remove(tab); }
        finally { followingToolSelection = false; }
        tab.closed();
    }

    java.awt.Component toolComponent(String key) {
        int index = toolIndex(key);
        if (index == 0) return monitoring;
        if (index < 0) return null;
        int selected = selectedPageIndex;
        selectPage(index, false);
        java.awt.Component result = index == 1 ? (files != null ? files : fileComponent) : pluginPages.get(pageTabs.get(index));
        // Layout test fixtures can provide a local file panel without a network-backed browser.
        if (index == 1 && result == null) for (var child : rightHost.getComponents())
            if (!pluginPages.containsValue(child)) { result = child; break; }
        if (index == 1) fileComponent = result;
        selectPage(selected, false);
        return result;
    }

    void refreshToolTheme(java.util.function.Consumer<java.awt.Component> refresh) {
        refresh.accept(navigation);
        refresh.accept(rightHost);
        refresh.accept(monitoring);
        if (status != null) {
            refresh.accept(status.summary());
            refresh.accept(status.detailContent());
        }
        if (files != null) {
            refresh.accept(files);
            refresh.accept(files.bottomToolbar());
        } else if (fileComponent != null) {
            refresh.accept(fileComponent);
        }
        pluginPages.values().forEach(refresh);
    }

    /** 底部工具窗只保留会话监控；文件和插件页交由右侧工具窗显示。 */
    public JPanel toolWindow() { return monitoring; }

    JComponent monitorSummary() { return status == null ? null : status.summary(); }

    void restoreMonitorSummary() {
        if (status != null) status.restoreSummary();
    }

    java.awt.Component rightToolWindow() { return rightHost; }

    private void installFiles(java.util.function.Supplier<SwingSftpBrowser> factory) {
        if (closed) return;
        if (files != null) { rightHost.remove(files); files.close(); files = null; }
        filesFactory = factory;
        selectPage(selectedPageIndex, false);
        toolPagesChanged.run();
    }

    /** EDT 使用的页面标识快照；使用稳定的页面标识。 */
    record ToolPage(int kind, String pluginId, WorkspacePage identity) {}

    ToolPage selectedToolPage() {
        int index = selectedPageIndex;
        if (index < 1 || index >= pageTabs.size()) return null;
        return new ToolPage(Math.min(index, 3), pagePluginIds.get(index), pageTabs.get(index));
    }

    int findToolPage(ToolPage page) {
        if (page == null) return -1;
        if (page.kind() < 3) return page.kind() < pageTabs.size() ? page.kind() : -1;
        int index = page.pluginId() == null ? pageTabs.indexOf(page.identity()) : pagePluginIds.indexOf(page.pluginId());
        return index >= 3 ? index : -1;
    }

    /** 铺满状态切换会话时沿用工具种类，未打开同一插件则回到插件列表。EDT 调用。 */
    void followToolPage(SwingSessionView previous) {
        int index = findToolPage(previous.selectedToolPage());
        selectToolPage(index >= 0 ? index : 2);
    }

    boolean prepareNotification(int index, java.util.UUID turn) {
        if (closed || index < 1 || index >= pageTabs.size()) return false;
        if (index == 1) return files != null || fileComponent != null;
        var page = pluginPages.get(pageTabs.get(index));
        return page != null && com.jlshell.plugin.loader.PluginNotifications.focusTurn(page.viewContent(), turn);
    }

    void selectToolPage(int index) {
        if (closed || index < 1 || index >= pageTabs.size()) return;
        WorkspacePage tab = pageTabs.get(index);
        selectPage(index, false);
        SwingUtilities.invokeLater(() -> {
            if (closed || !model.pages().contains(tab)) return;
            followingToolSelection = true;
            try { model.select(tab); }
            finally { followingToolSelection = false; }
        });
    }

    int selectedPageIndex() { return selectedPageIndex; }

    record ToolPageOption(int index, String title) {}

    List<ToolPageOption> toolPageOptions() {
        var result = new java.util.ArrayList<ToolPageOption>();
        for (int index = 1; index < pageTitles.size(); index++)
            result.add(new ToolPageOption(index, pageTitles.get(index)));
        return List.copyOf(result);
    }

    String selectedPageTitle() {
        int index = selectedPageIndex;
        return index >= 0 && index < pageTitles.size() ? pageTitles.get(index) : "";
    }

    /** 与会话工具标题合并显示，避免内容区重复占用一整行导航空间。 */
    JPanel toolNavigation() { return navigation; }

    JPanel monitorNavigation() {
        JPanel item = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        item.setOpaque(false);
        item.add(new JLabel(monitoringTitle, new WorkbenchIcon(WorkbenchIcon.Kind.MONITOR), JLabel.LEFT));
        return item;
    }

    public void setToolPageAction(IntConsumer action) {
        showToolPage = action == null ? index -> {} : action;
    }

    /** 插件可动态 openTab/closeTab/updateTabTitle，必须同步原有 WorkspacePage 模型。EDT 调用。 */
    void publishPages() {
        if (closed) return;
        titleListeners.entrySet().removeIf(entry -> {
            if (model.pages().contains(entry.getKey())) return false;
            entry.getValue().close(); return true;
        });
        contentListeners.entrySet().removeIf(entry -> {
            if (model.pages().contains(entry.getKey())) return false;
            entry.getValue().close(); return true;
        });
        for (WorkspacePage tab : model.pages()) {
            if (!titleListeners.containsKey(tab)) {
                final boolean[] initial = {true};
                var subscription = tab.textProperty().subscribe(title -> {
                    if (initial[0]) { initial[0] = false; return; }
                    SwingUtilities.invokeLater(this::publishPages);
                });
                titleListeners.put(tab, subscription);
            }
            if (!contentListeners.containsKey(tab)) {
                final boolean[] initial = {true};
                var subscription = tab.contentProperty().subscribe(next -> {
                    if (initial[0]) { initial[0] = false; return; }
                    com.jlshell.ui.support.UiThread.run(() -> {
                        var prepared = preparedPages.remove(tab); if (prepared != null) prepared.releaseModel().run();
                        var page = pluginPages.remove(tab);
                        if (page != null) { if (page.getParent() != null) page.getParent().remove(page); page.close(); }
                        publishPages();
                    });
                });
                contentListeners.put(tab, subscription);
            }
        }
        preparedPages.entrySet().removeIf(entry -> {
            if (model.pages().contains(entry.getKey())) return false;
            entry.getValue().releaseModel().run(); return true;
        });
        for (int index = 2; index < model.pages().size(); index++) {
            WorkspacePage tab = model.pages().get(index);
            preparedPages.computeIfAbsent(tab, SwingPluginPage::prepare);
        }
        List<WorkspacePage> tabs = List.copyOf(model.pages());
        var prepared = new java.util.IdentityHashMap<>(preparedPages);
        List<Page> pages = model.pages().stream().map(tab -> new Page(tab, tab.getText(), (String) tab.getProperties().get("pluginId"))).toList();
        int selected = model.selectedIndex();
        List<PluginsTabView.PinnedShortcut> shortcuts = pinnedShortcuts == null ? List.of() : List.copyOf(pinnedShortcuts);
        com.jlshell.ui.support.UiThread.run(() -> {
            if (closed) return;
            pageTabs = tabs;
            pageTitles = pages.stream().map(Page::title).toList();
            pagePluginIds = pages.stream().map(Page::pluginId).toList();
            // 使用不可变页面快照。
            nativePrepared = prepared;
            pluginPages.entrySet().removeIf(entry -> {
                if (tabs.contains(entry.getKey())) return false;
                if (entry.getValue().getParent() != null) entry.getValue().getParent().remove(entry.getValue()); entry.getValue().close(); return true;
            });
            navigation.removeAll();
            ButtonGroup group = new ButtonGroup();
            for (int index = 1; index < Math.min(3, pages.size()); index++) {
                Page page = pages.get(index);
                int pageIndex = index;
                WorkbenchIcon.Kind iconKind = index == 1 ? WorkbenchIcon.Kind.FOLDER
                        : index == 2 ? WorkbenchIcon.Kind.PLUGIN : WorkbenchIcon.Kind.LAYOUT;
                JToggleButton selector = new JToggleButton(new WorkbenchIcon(iconKind));
                selector.putClientProperty("JButton.buttonType", "toolBarButton");
                selector.putClientProperty("jlshell.pageIndex", index);
                selector.setFocusable(false);
                selector.setPreferredSize(new Dimension(30, 30));
                selector.setMaximumSize(new Dimension(30, 30));
                selector.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
                selector.setToolTipText(page.title());
                selector.getAccessibleContext().setAccessibleName(page.title());
                selector.addActionListener(event -> {
                    boolean alreadySelected = selectedPageIndex == pageIndex;
                    SwingUtilities.invokeLater(() -> model.select(page.tab()));
                    if (alreadySelected) showToolPage.accept(pageIndex);
                });
                group.add(selector);
                navigation.add(selector);
                navigation.add(javax.swing.Box.createVerticalStrut(6));
            }
            for (PluginsTabView.PinnedShortcut shortcut : shortcuts) {
                JToggleButton selector = new JToggleButton(PluginIcons.icon(shortcut.title(), shortcut.icon(), 18, true));
                selector.setName("plugin-shortcut-" + shortcut.id());
                selector.putClientProperty("jlshell.pluginKey", "plugin:" + shortcut.id());
                selector.putClientProperty("JButton.buttonType", "toolBarButton");
                int openedIndex = -1;
                for (int i = 0; i < pages.size(); i++) if (shortcut.id().equals(pages.get(i).pluginId())) openedIndex = i;
                selector.putClientProperty("jlshell.pageIndex", openedIndex);
                selector.setFocusable(false);
                selector.setPreferredSize(new Dimension(30, 30));
                selector.setMaximumSize(new Dimension(30, 30));
                selector.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
                selector.setToolTipText(shortcut.title());
                selector.getAccessibleContext().setAccessibleName(shortcut.title());
                int pageIndex = openedIndex;
                selector.addActionListener(event -> {
                    if (pageIndex >= 0 && selectedPageIndex == pageIndex) showToolPage.accept(pageIndex);
                    else shortcut.open().run();
                });
                group.add(selector); navigation.add(selector);
                navigation.add(javax.swing.Box.createVerticalStrut(6));
            }
            selectPage(selected, false);
            toolPagesChanged.run();
            navigation.revalidate();
            navigation.repaint();
        });
    }

    private void installChrome(java.util.function.Supplier<SwingServerMonitor> monitorFactory) {
        if (closed) { monitorFactory.get().close(); return; }
        if (status != null) { monitoring.remove(status); status.close(); }
        status = monitorFactory.get();
        monitoring.add(status, BorderLayout.CENTER);
        toolPagesChanged.run();
        revalidate();
    }

    void requestTerminalFocus() {
        if (!closed && handle != null && handle.component().isShowing()) handle.requestFocus();
    }

    /** EDT only. The handle reuses its snapshot while the screen is unchanged. */
    public TerminalHistory historySnapshot() {
        if (handle == null) return pastOutput;
        String current = handle.historySnapshot();
        if (current != liveSnapshot) {
            liveSnapshot = current;
            combinedOutput = pastOutput.append(current);
        }
        return combinedOutput;
    }

    public void restoreHistory(TerminalHistory history) {
        if (closed) return;
        pastOutput = connectedAt == null ? history : history.resumed(connectedAt.toEpochMilli());
        combinedOutput = pastOutput;
        liveSnapshot = "";
        if (handle != null) handle.restoreScrollback(pastOutput);
    }

    private void showLiveTerminal() {
        terminalBody.removeAll();
        handle.restoreScrollback(pastOutput);
        terminalBody.add(handle.component());
        terminalBody.revalidate();
        terminalBody.repaint();
    }

    public void attach(TerminalViewHandle viewHandle) {
        UiThread.run(() -> {
            if (closed) return;
            handle = viewHandle; connectionState = "connected"; connectedAt = java.time.Instant.now();
            pastOutput = pastOutput.resumed(connectedAt.toEpochMilli());
            combinedOutput = pastOutput;
            liveSnapshot = "";
            javax.swing.JComponent component = viewHandle.component();
            TerminalPopupBridge.install(component, terminalSettingsLabel,
                    () -> SwingUtilities.invokeLater(terminalView::openFontSettings));
            if (!localSession) {
                JComponent dropTarget = component instanceof JlshellJediTermWidget widget
                        ? widget.getTerminalPanel() : component;
                dropTarget.setTransferHandler(new TerminalFileUpload(viewHandle));
            }
            component.setVisible(true);
            terminal.setVisible(true);
            showLiveTerminal();
            if(isShowing()) viewHandle.requestFocus();
        });
    }

    private final class TerminalFileUpload extends TransferHandler {
        private final TerminalViewHandle dropHandle;

        TerminalFileUpload(TerminalViewHandle dropHandle) {
            this.dropHandle = dropHandle;
        }

        @Override public boolean canImport(TransferSupport support) {
            if (closed || handle != dropHandle || filesFactory == null
                    || files != null && !files.acceptsTerminalUpload()
                    || !SwingSftpBrowser.supportsUpload(support)
                    || (support.getSourceDropActions() & COPY) == 0) return false;
            support.setDropAction(COPY);
            return true;
        }

        @Override public boolean importData(TransferSupport support) {
            if (!canImport(support)) return false;
            String cwd = terminalView.cwdProperty().get();
            return ensureFiles().uploadFromTerminal(support.getTransferable(), cwd, () -> {
                selectToolPage(1);
                showToolPage.accept(1);
            });
        }
    }

    public void disconnected(String reason, Runnable reconnect) {
        // Capture the last visible output before TerminalWorkspaceView disposes the terminal.
        UiThread.run(() -> {
            if (closed) return;
            if (connectionState.equals("connected")) {
                var now = java.time.Instant.now();
                pastOutput = historySnapshot().disconnected(now.toEpochMilli());
                com.jlshell.core.support.RecentApplicationLogs.shared().append(now, "INFO", "Connection",
                        i18n.get("statusbar.sessionEnded", statusName), notificationTarget);
            }
            combinedOutput = pastOutput;
            liveSnapshot = "";
            handle = null; connectionState = "disconnected"; connectedAt = null;
            if (status != null) status.disconnected();
            if (files != null) files.disconnected();
            terminalBody.removeAll();
            terminalBody.add(TerminalHistoryView.panel(pastOutput, reason, i18n, reconnect, true));
            terminalBody.revalidate();
            terminalBody.repaint();
        });
    }

    public void close() {
        if (closed) return;
        closed = true;
        handle = null;
        pastOutput = combinedOutput = TerminalHistory.EMPTY;
        liveSnapshot = "";
        showToolPage = index -> {};
        toolPagesChanged = () -> {};
        terminalBody.removeAll();
        pluginPages.values().forEach(SwingPluginPage::close); pluginPages.clear();
        nativePrepared = java.util.Map.of();
        if (files != null) files.close();
        filesFactory = null;
        if (status != null) status.close();
        if (tabSubscription != null) tabSubscription.close();
        if (pinnedSubscription != null) pinnedSubscription.close();
        if (selectionSubscription != null) selectionSubscription.close();
        if (terminalViewSubscription != null) terminalViewSubscription.close();
        titleListeners.values().forEach(Registration::close); titleListeners.clear();
        contentListeners.values().forEach(Registration::close); contentListeners.clear();
        preparedPages.values().forEach(page -> page.releaseModel().run()); preparedPages.clear();
    }
}
