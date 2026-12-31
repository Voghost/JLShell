package com.jlshell.ui.swing;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.support.RecentApplicationLogs;
import com.jlshell.plugin.loader.PluginNotifications;
import com.jlshell.plugin.loader.store.WorkbenchOptions;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.model.FavoriteConnectionProfile;
import com.jlshell.ui.model.FolderProfile;
import com.jlshell.ui.model.FolderHierarchy;
import com.jlshell.ui.model.ProjectProfile;
import com.jlshell.ui.model.RecentSessionProfile;
import com.jlshell.ui.model.SidebarItem;
import com.jlshell.ui.theme.AppTheme;
import com.jlshell.ui.swing.idea.IdeaListPopup;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Swing 主工作台。只负责布局、输入与绘制，通过 Actions 使用原有应用动作。 */
public final class SwingWorkbench implements AutoCloseable {
    public record Actions(Runnable create, Runnable folder, Runnable edit, Runnable delete, Runnable refresh,
                          Runnable preferences, Runnable projects, Runnable toggleSidebar, Runnable quit,
                          Consumer<ConnectionProfile> connect, Consumer<List<SidebarItem>> select,
                          Consumer<ProjectProfile> project, Consumer<Set<String>> collapsed,
                          Consumer<Object> selectTab, java.util.function.BiConsumer<Object, Integer> reorder,
                          java.util.function.BiConsumer<List<SidebarItem>, String> move,
                          java.util.function.BiConsumer<SidebarItem, java.util.function.Consumer<List<SwingMenuBridge.Item>>> context,
                          java.util.function.BiConsumer<Object, java.util.function.Consumer<List<SwingMenuBridge.Item>>> tabContext,
                          java.util.function.BiConsumer<String, String> setSetting,
                          Runnable focusActiveConnection) {
        /** Backward-compatible constructor for UI tests and embedders using the original action set. */
        public Actions(Runnable create, Runnable folder, Runnable edit, Runnable delete, Runnable refresh,
                       Runnable preferences, Runnable projects, Runnable toggleSidebar, Runnable quit,
                       Consumer<ConnectionProfile> connect, Consumer<List<SidebarItem>> select,
                       Consumer<ProjectProfile> project, Consumer<Set<String>> collapsed,
                       Consumer<Object> selectTab, java.util.function.BiConsumer<Object, Integer> reorder,
                       java.util.function.BiConsumer<List<SidebarItem>, String> move,
                       java.util.function.BiConsumer<SidebarItem, Consumer<List<SwingMenuBridge.Item>>> context,
                       java.util.function.BiConsumer<Object, Consumer<List<SwingMenuBridge.Item>>> tabContext) {
            this(create, folder, edit, delete, refresh, preferences, projects, toggleSidebar, quit,
                    connect, select, project, collapsed, selectTab, reorder, move, context, tabContext,
                    (key, value) -> {}, () -> {});
        }
    }

    public static final List<String> TEXT_KEYS = List.of(
            "notifications.ALL", "notifications.CONNECTION", "notifications.TRANSFER", "notifications.AI",
            "notifications.PLUGIN", "notifications.OTHER", "notifications.success", "notifications.failed", "notifications.read",
            "notifications.clear", "notifications.desktop", "notifications.privacy", "notifications.ai.done",
            "notifications.pending", "notifications.ai.approval",
            "notifications.ai.failed", "notifications.transfer.failed", "notifications.transfer.done", "notifications.connection.failed",
            "statusbar.tasks", "statusbar.activity", "statusbar.needsAttention", "statusbar.noLogs", "statusbar.recentLogs", "statusbar.local", "statusbar.connected", "statusbar.connecting", "statusbar.disconnected", "statusbar.transfers", "statusbar.time", "statusbar.level", "statusbar.source", "statusbar.message", "statusbar.session","action.newConnection", "sidebar.newFolder",
            "action.editConnection", "action.deleteConnection", "action.refresh", "action.preferences",
            "action.connect", "sidebar.toggle", "sidebar.connections", "sidebar.search.prompt", "project.menu.manage",
            "project.label.default", "welcome.tagline", "welcome.favoriteHint", "welcome.recentHint", "welcome.title", "welcome.subtitle", "welcome.quickStart",
            "welcome.help.shortcuts", "welcome.help.newConnection", "welcome.help.refreshConnections",
            "welcome.help.doubleClick", "welcome.help.rightClick", "welcome.recentConnections",
            "welcome.favorites", "welcome.noRecentConnections", "welcome.noFavorites", "tab.close", "tab.close.tooltip",
            "workspace.tools", "workspace.hideTools", "workspace.maximizeTool", "workspace.restoreTool", "workspace.toolConnections", "workspace.monitoring", "workspace.moveToolBottom", "workspace.moveToolRight", "workspace.moveToolBottomLeft", "workspace.moveToolBottomRight", "workspace.dragCancel", "workspace.plugins", "workspace.closeProgram", "menu.main",
            "project.popup.current", "project.popup.other", "project.popup.defaultDescription",
            "project.search.prompt", "switcher.empty", "settings.quick.plugins", "settings.quick.shortcuts", "settings.quick.theme",
            "settings.quick.glass", "settings.quick.terminal", "settings.quick.import", "settings.quick.api",
            "settings.quick.view", "settings.quick.account", "menu.help.about", "menu.help.checkUpdates",
            "menu.view", "menu.account", "menu.file", "menu.connections", "menu.help", "menu.settings",
            "theme.dark", "theme.light", "preferences.tab.plugins", "preferences.tab.shortcuts",
            "focusMode.enter", "focusMode.exit", "workspace.openSessions", "workspace.noOpenSessions", "tab.closeLeft", "tab.closeRight",
            "tab.closeOthersInGroup", "tab.closeAllInGroup", "tab.splitRight", "tab.splitDown", "tab.moveToGroup",
            "tab.changeSplitOrientation", "tab.unsplit", "tab.unsplitAll", "tab.emptyGroup", "tab.closeEmptyGroup", "tab.duplicateSession", "tab.groupMenu",
            "sidebar.sortBy", "sidebar.sort.custom", "sidebar.sort.name", "sidebar.sort.type", "sidebar.sort.modifiedNewest", "sidebar.sort.modifiedOldest",
            "sidebar.sort.foldersFirst", "sidebar.expandAll", "sidebar.collapseAll", "sidebar.focus");

    private final JFrame frame = new JFrame("JLShell");
    private final TerminalBackdrop backdrop = new TerminalBackdrop(frame);

    public void applyTerminalBackdrop(com.jlshell.terminal.model.TerminalColorScheme scheme) {
        backdrop.update(scheme);
    }

    public void setGlassStyle(com.jlshell.ui.theme.GlassStyle style) {
        WorkbenchGlass.setStyle(frame.getRootPane(), style);
        updateGlassControls();
    }

    public void setChromeTransparency(int percent) {
        WorkbenchGlass.setTransparency(frame.getRootPane(), percent);
        updateGlassControls();
    }

    private void updateGlassControls() {
        boolean glass = WorkbenchGlass.transparency(mainToolbar) > 0;
        Color foreground = UIManager.getColor("Label.foreground");
        connectionName.setForeground(isTerminalFocusMode() || glass ? foreground : SwingTheme.color("secondary"));
        // Keep secondary actions on the same material, including when no connection is selected.
        var actionStyle = glass ? WorkbenchGlass.secondaryAction(foreground) : null;
        runButton.putClientProperty(FlatClientProperties.STYLE, actionStyle);
        updateWelcomeGlass(actionStyle);
    }

    private long appliedThemeRevision = SwingTheme.revision();
    private final Actions actions;
    private final Map<String, String> texts;
    private String orderKey = "ui.sidebar.order.default";
    private SidebarOrder order = new SidebarOrder("");
    private String sidebarSort = "name";
    private boolean foldersAlwaysOnTop = true;
    private final JPanel sidebar = new JPanel(new BorderLayout());
    private TreePath hoveredConnectionPath;
    private final JTree tree = new JTree(new DefaultMutableTreeNode()) {
        @Override public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof JViewport viewport && viewport.getHeight() >= getPreferredSize().height;
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                if (WorkbenchGlass.transparency(this) == 0) {
                    g.setColor(getBackground());
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
                Rectangle bounds = hoveredConnectionPath == null ? null : getPathBounds(hoveredConnectionPath);
                if (bounds != null && !isPathSelected(hoveredConnectionPath)) {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(SwingTheme.color("treeHover"));
                    g.fillRoundRect(4, bounds.y, Math.max(0, getWidth() - 8), bounds.height, 6, 6);
                }
            } finally { g.dispose(); }
            super.paintComponent(graphics);
        }
    };
    private final JTextField search = new JTextField();
    private final JButton projects = new ChevronButton("JLShell");
    private List<ProjectProfile> projectChoices = List.of();
    private ProjectProfile activeProject;
    private java.util.function.Consumer<java.util.function.Consumer<List<SwingMenuBridge.Item>>> menuProvider;
    private final JButton settingsButton;
    private final JButton terminalFocusButton = new HeaderButton(new WorkbenchIcon(WorkbenchIcon.Kind.ENTER_FOCUS));
    private final JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
    private final JPanel focusedTitle = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    private final JPanel workbenchCards = new JPanel(new CardLayout());
    private final JPanel focusedTerminal = new JPanel(new BorderLayout());
    private String focusShortcut = "";
    private Object focusedTab;
    private JTabbedPane tabs;
    private final WorkspaceSplitLayout workspaceSplits;
    private final Map<JTabbedPane, TabDragController> tabDrags = new IdentityHashMap<>();
    private final Map<Object, Runnable> tabCloseActions = new LinkedHashMap<>();
    private final java.beans.PropertyChangeListener groupFocus = event -> {
        if (!(event.getNewValue() instanceof Component focused)) return;
        for (JTabbedPane group : List.copyOf(tabDrags.keySet())) {
            if (SwingUtilities.isDescendingFrom(focused, group) && group != tabs) { activateGroup(group, true); break; }
        }
    };
    private final JPanel headerMenus = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    // The transparent tab strip shares the side panel tone. Each session paints its own canvas.
    private final IslandPanel workspace = IslandPanel.workbench(new CardLayout(),
            SystemInfo.isWindows ? "canvas" : "panel", "frame");
    private final JPanel welcome = new JPanel(new BorderLayout());
    private final JButton welcomeFolder = new JButton();
    private final JPanel welcomeTools = SystemInfo.isWindows ? new WelcomeStrip(8)
            : new JPanel(new FlowLayout(FlowLayout.LEADING, 10, 0));
    private final JButton welcomeCreate = new JButton();
    private final JPanel connectionSection = IslandPanel.workbench(new BorderLayout(), "panel", "frame");
    private boolean connectionsVisible = true;
    private double sidebarSplitRatio = -1;
    private String navigationBeforeFocus;
    private final ResizeSplitPane sidebarSections = new ResizeSplitPane(JSplitPane.VERTICAL_SPLIT);
    private final IslandPanel programNavigation = IslandPanel.workbench(new CardLayout(), "canvas", "frame");
    private final JPanel programBody = new JPanel(new CardLayout());
    private final JPanel programWorkspace = new PluginPanel(new BorderLayout());
    private final JLabel programTitle = new JLabel();
    private final ProgramToolStripe programStripe = new ProgramToolStripe();
    private final Map<String, WorkbenchOptions> programOptions = new HashMap<>();
    private final Map<String, ProgramPage> programPages = new LinkedHashMap<>();
    private String activeProgram, navigationProgram;
    private boolean restoreMaximizedTool;

    private record ProgramPage(String title, JComponent content, JComponent navigation, ProgramTab.Group tabs) {}
    private final JPanel recent = new JPanel();
    private final JPanel favorites = new JPanel();
    private SwingStatusBar status;
    private final JPanel mainToolbar = new WorkbenchBar(new BorderLayout()) {
        @Override protected void paintComponent(Graphics graphics) {
            if (SystemInfo.isWindows) WorkbenchGlass.paintSolidBar(this, graphics, true);
            else WorkbenchGlass.paintFrame(this, graphics, true);
        }
    };
    private final java.util.concurrent.CompletableFuture<Void> firstPaint = new java.util.concurrent.CompletableFuture<>();
    private final JPanel root = new JPanel(new BorderLayout()) {
        @Override protected void paintComponent(Graphics graphics) {
            // AWT may clear the content pane's opaque flag when switching native
            // surfaces. Always cover the whole client area, including the rails.
            WorkbenchGlass.paintFrame(this, graphics, false);
        }

        @Override protected void paintChildren(Graphics graphics) {
            super.paintChildren(graphics);
            if (isShowing() && getWidth() > 0 && getHeight() > 0) firstPaint.complete(null);
        }
    };

    public java.util.concurrent.CompletableFuture<Void> firstPaint() { return firstPaint; }
    private final ResizeSplitPane vertical = new ResizeSplitPane(JSplitPane.VERTICAL_SPLIT);
    private final JPanel toolDock = IslandPanel.workbench(new BorderLayout(), "canvas", "frame");
    private final JPanel dockBody = new JPanel(new BorderLayout());
    private final JPanel bottomLeftSummary = new JPanel(new BorderLayout());
    private final JLabel bottomLeftTitle = new DockTitle("workspace.bottomLeftToolTitle");
    private final Map<ToolDockState.Anchor, JButton> toolCloseButtons = new EnumMap<>(ToolDockState.Anchor.class);
    private final JPanel rightDockContainer = new JPanel(new BorderLayout());
    private final JPanel rightToolDock = IslandPanel.workbench(new BorderLayout(), "canvas", "frame");
    private final JPanel rightDockBody = new JPanel(new BorderLayout());
    private final JLabel rightDockTitle = new DockTitle("workspace.rightToolTitle");
    private final JButton toolConnection = new ChevronButton();
    private final JPanel rightToolNavigationHost = new JPanel();
    private final JPanel leftBottomStripe = stripeColumn();
    private final JPanel rightBottomStripe = stripeColumn();
    private JPanel leftRail;
    private final JPanel rightRail = new JPanel(new BorderLayout());
    private final JButton toolStripe;
    private final JButton projectStripe;
    private final ResizeSplitPane mainSplit = new ResizeSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private final JPanel horizontalDock = new JPanel(new BorderLayout());
    private final JPanel workspaceCards = new JPanel(new CardLayout());
    private final JPanel maximizedWorkspace = new JPanel(new BorderLayout());
    private final ResizeSplitPane maximizedSplit = new ResizeSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private JButton maximizeToolButton;
    private int dockDragGeneration;
    private final ToolDragFeedback toolDragFeedback = new ToolDragFeedback(frame);
    private JComponent toolDragSource;
    private String draggingToolKey;
    private final java.awt.event.AWTEventListener toolDragEventListener = event -> {
        if (draggingToolKey == null) return;
        if (event instanceof MouseEvent mouse && mouse.getID() == MouseEvent.MOUSE_RELEASED
                && SwingUtilities.isLeftMouseButton(mouse) && mouse.getSource() != toolDragSource) {
            forwardToolDragEvent(mouse);
        } else if (event instanceof WindowEvent window && window.getWindow() == frame
                && window.getID() == WindowEvent.WINDOW_LOST_FOCUS) {
            Window opposite = window.getOppositeWindow();
            if (!isOwnedByWorkbench(opposite)) cancelToolDrag();
        }
    };
    private AbstractButton draggedStripeButton;
    private final JComponent stripeDropSlot = new JComponent() {
        protected void paintComponent(Graphics g) {
            Graphics2D copy=(Graphics2D)g.create();
            try { copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                copy.setColor(UIManager.getColor("Component.focusColor"));copy.fillRoundRect(1,1,getWidth()-2,getHeight()-2,7,7);
            } finally {copy.dispose();}
        }
    };
    private JPanel dropStripeHost;
    private int dropStripeIndex=-1;
    private Cursor toolDragCursor;
    private final ToolDockState toolLayout;
    private String rightKey = "files", bottomLeftKey = "monitor", bottomRightKey;
    private final JPanel bottomRightBody = new JPanel(new BorderLayout());
    private final JPanel bottomRightSummary = new JPanel(new BorderLayout());
    private final JLabel bottomRightTitle = new DockTitle("workspace.bottomRightToolTitle");
    private final JPanel bottomRightDock = IslandPanel.workbench(new BorderLayout(), "canvas", "frame");
    private final JSplitPane bottomSplit = new ResizeSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private boolean layingOutTools;
    private final javax.swing.Timer saveLayoutTimer = new javax.swing.Timer(250, event -> persistToolLayout());
    private final JComponent dockPreview = new JComponent() {
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try { g.setComposite(AlphaComposite.SrcOver.derive(.38f)); g.setColor(UIManager.getColor("Component.focusColor")); g.fillRect(0, 0, getWidth(), getHeight());
            } finally { g.dispose(); }
        }
    };
    private boolean rightToolMaximized;
    private int rightDockRestoreDivider = -1;
    private final JButton menuButton;
    private final JButton runButton;
    private final JButton connectionName = new ChevronButton();
    private final javax.swing.Timer searchDelay = new javax.swing.Timer(140, event -> rebuildTree());
    private List<JMenu> mainMenus = List.of();
    private JMenuBar appMenuBar;
    private boolean toolWindowVisible = true;
    private boolean bottomRightWindowVisible;
    private Component toolWindowOwner;
    private static final int MIN_MONITOR_DOCK_HEIGHT = ToolDockState.MONITOR_HEIGHT;
    private int dockHeight = MIN_MONITOR_DOCK_HEIGHT;
    private int rightDockWidth = 380;
    private boolean rightToolWindowVisible;
    private Component rightToolWindowOwner;
    private int rightToolPageIndex = -1;
    private final Map<Object, JPanel> tabHosts = new LinkedHashMap<>();
    private final ResizeSplitPane split = new ResizeSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private final Map<Object, JComponent> tabViews = new LinkedHashMap<>();
    private Consumer<List<Object>> workspaceRestored = order -> {};
    private PendingLayout pendingLayout;
    private boolean resumeQueued;
    private record PendingLayout(WorkspaceLayout layout, Function<Object, String> key) {}
    private final Map<Object, String> tabConnectionSummaries = new LinkedHashMap<>();
    private final Map<Component, Object> viewTabs = new IdentityHashMap<>();
    private List<ConnectionProfile> profiles = List.of();
    private List<FolderProfile> folders = List.of();
    private FolderHierarchy folderHierarchy = FolderHierarchy.from(List.of());
    private final Map<String, ConnectionProfile> profilesById = new HashMap<>();
    private final Map<String, ConnectionSystem> systems = new HashMap<>();
    private Map<String, java.time.Instant> profileUpdatedAt = Map.of();
    private final Set<String> collapsed = new HashSet<>();
    private boolean rebuilding;
    private boolean selectingTab;
    private boolean sidebarVisible = true;
    private static final int WINDOWS_SIDEBAR_MIN = 180;
    private static final int WINDOWS_WORKSPACE_MIN = 220;
    private static final int RIGHT_DOCK_RESERVE = 220;
    private static final String WINDOW_SIZE_SETTING = "ui.workspace.windowSize";
    private boolean windowSizeReady;
    private Dimension lastSavedWindowSize;
    private Map<String, String> shutdownLayoutSnapshot;
    private final javax.swing.Timer saveWindowSizeTimer = new javax.swing.Timer(300, event -> persistWindowSize());
    private int sidebarWidth = 280;
    private final Map<KeyStroke, Runnable> shortcuts = new HashMap<>();
    private final KeyEventDispatcher shortcutDispatcher = event -> {
        if (event.getID() != java.awt.event.KeyEvent.KEY_PRESSED || !frame.isActive()) return false;
        if (event.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE && toolDragFeedback.isShowing()) {
            cancelToolDrag(); return true;
        }
        Runnable action = shortcuts.get(KeyStroke.getKeyStrokeForEvent(event));
        if (action == null) {
            KeyStroke pressed = KeyStroke.getKeyStrokeForEvent(event);
            if (KeyStroke.getKeyStroke("shift F10").equals(pressed)
                    || KeyStroke.getKeyStroke("CONTEXT_MENU").equals(pressed)) {
                if (isTerminalFocusMode()) return false;
                Object id = viewTabs.get(tabs.getSelectedComponent());
                if (id == null) return false;
                Rectangle bounds = tabs.getBoundsAt(tabs.getSelectedIndex());
                showTabContext(id, tabs, new Point(bounds.x, bounds.y + bounds.height));
                event.consume();
                return true;
            }
            KeyStroke closeKey = KeyStroke.getKeyStroke(com.formdev.flatlaf.util.SystemInfo.isMacOS ? "meta W" : "ctrl F4");
            if (!closeKey.equals(KeyStroke.getKeyStrokeForEvent(event)) || tabs.getSelectedComponent() == null) return false;
            action = tabCloseActions.get(viewTabs.get(tabs.getSelectedComponent()));
            if (action == null) return false;
        }
        action.run();
        event.consume();
        return true;
    };

    public SwingWorkbench(Actions actions, Map<String, String> texts) {
        this(actions, texts, false);
    }

    public SwingWorkbench(Actions actions, Map<String, String> texts, boolean glass) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Workbench requires EDT");
        this.actions = actions;
        this.texts = Map.copyOf(texts);
        toolLayout = ToolDockState.decode(texts.get(ToolDockState.SETTING));
        sidebarWidth = toolLayout.sidebar;
        dockHeight = toolLayout.height;
        rightDockWidth = toolLayout.width;
        toolWindowVisible = toolLayout.leftVisible;
        bottomRightWindowVisible = toolLayout.bottomRightVisible;
        rightToolWindowVisible = toolLayout.rightVisible;
        bottomLeftKey = toolLayout.leftSelected; bottomRightKey = toolLayout.bottomRightSelected; rightKey = toolLayout.rightSelected;
        saveLayoutTimer.setRepeats(false);
        saveWindowSizeTimer.setRepeats(false);
        toolDragFeedback.setEventForwarder(this::forwardToolDragEvent);
        dockPreview.setName("workspace.toolDropPreview");
        stripeDropSlot.setName("workspace.toolDropSlot");
        stripeDropSlot.setPreferredSize(new Dimension(30,30));stripeDropSlot.setMinimumSize(new Dimension(30,30));stripeDropSlot.setMaximumSize(new Dimension(30,30));
        stripeDropSlot.setAlignmentX(Component.CENTER_ALIGNMENT);
        String configuredSort = texts.get("ui.sidebar.sort");
        sidebarSort = configuredSort != null
                && Set.of("custom", "name", "type", "modified-newest", "modified-oldest").contains(configuredSort)
                ? configuredSort : "name";
        foldersAlwaysOnTop = !"false".equals(texts.get("ui.sidebar.foldersFirst"));
        tabs = createTabGroup();
        workspaceSplits = new WorkspaceSplitLayout(tabs, this::createTabGroup);
        toolStripe = button(WorkbenchIcon.Kind.MONITOR, "workspace.tools", () -> toggleDockedTool("monitor"));
        projectStripe = railButton(WorkbenchIcon.Kind.SSH, "sidebar.toggle", () -> {
            pendingLayout = null;
            if (compactRightDock()) {
                hideDock(ToolDockState.Anchor.RIGHT);
                if (connectionsVisible && !optionsFor(navigationProgram).exclusive()) return;
            }
            boolean exclusivePage = optionsFor(activeProgram).exclusive();
            boolean exclusiveNavigation = optionsFor(navigationProgram).exclusive();
            if (exclusivePage) hideProgramWorkspace();
            if (exclusiveNavigation) showProgramNavigation(null);
            if ((exclusivePage || exclusiveNavigation) && connectionsVisible) return;
            actions.toggleSidebar().run();
        });
        menuButton = button(WorkbenchIcon.Kind.MENU, "menu.main", this::showMainMenu);
        runButton = button(WorkbenchIcon.Kind.RUN, "action.connect", this::connectSelection);
        settingsButton = new HeaderButton(new WorkbenchIcon(WorkbenchIcon.Kind.SETTINGS));
        settingsButton.setPreferredSize(new Dimension(28, 28));
        settingsButton.setFocusable(false);
        settingsButton.setToolTipText(text("action.preferences"));
        settingsButton.getAccessibleContext().setAccessibleName(text("action.preferences"));
        settingsButton.addActionListener(event -> showSettingsMenu());
        configureWindowHeader();
        backdrop.prepare(glass);
        frame.getRootPane().addPropertyChangeListener(com.jlshell.terminal.support.RefreshableTerminalPanel.BACKDROP_ACTIVE,
                e -> updateGlassControls());
        frame.getRootPane().putClientProperty("jlshell.workbench", this);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(shortcutDispatcher);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent event) { actions.quit().run(); }
        });
        frame.setIconImage(SwingBrandIcon.image());
        root.setBackground(SwingTheme.color("frame"));
        root.add(buildMainToolbar(), BorderLayout.NORTH);
        JPanel normalBody = new JPanel(new BorderLayout());
        normalBody.setOpaque(false);
        focusedTerminal.setName("workspace.focusedTerminal");
        focusedTerminal.setOpaque(false);
        workbenchCards.setOpaque(false);
        workbenchCards.add(normalBody, "workbench");
        workbenchCards.add(focusedTerminal, "terminal");
        root.add(workbenchCards, BorderLayout.CENTER);
        leftRail = buildRail();
        normalBody.add(leftRail, BorderLayout.WEST);
        buildSidebar();
        workspace.add(buildWelcome(), "welcome");
        workspace.add(workspaceSplits, "tabs");
        workspace.add(buildProgramWorkspace(), "program");
        split.setLeftComponent(sidebar);
        split.setRightComponent(workspace);
        split.setResizeWeight(0);
        split.setContinuousLayout(true);
        sidebar.setMinimumSize(new Dimension(SystemInfo.isWindows ? WINDOWS_SIDEBAR_MIN : 240, 0));
        workspace.setMinimumSize(new Dimension(SystemInfo.isWindows ? WINDOWS_WORKSPACE_MIN : 240, 0));
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setOpaque(false);
        split.setDividerSize(4);
        split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, event -> {
            if (rightToolMaximized || !sidebarVisible || split.getDividerLocation() <= 0) return;
            if (SystemInfo.isWindows && (layingOutTools || split.isLayingOut())) return;
            sidebarWidth = split.getDividerLocation();
        });
        buildToolDock();
        buildRightToolDock();
        mainSplit.setLeftComponent(split);
        mainSplit.setName("workspace.rightSplit");
        mainSplit.setRightComponent(null);
        mainSplit.setResizeWeight(1);
        mainSplit.setContinuousLayout(true);
        mainSplit.setBorder(BorderFactory.createEmptyBorder());
        mainSplit.setOpaque(false);
        mainSplit.setDividerSize(0);
        mainSplit.setEnabled(false);
        mainSplit.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) {
                fitWindowsSidebar();
                if (activeProgram == null && !layingOutTools && mainSplit.getRightComponent() == rightDockContainer
                        && rightToolDock.isVisible()) {
                    // resizeWeight 已维持正常宽度。拖动窗口时仅校正受限尺寸，避免重走切换工具的布局。
                    layingOutTools = true;
                    try { sizeRightDock(sidebarWidth, -1); }
                    finally { layingOutTools = false; }
                }
            }
        });
        horizontalDock.setOpaque(false);
        horizontalDock.add(mainSplit, BorderLayout.CENTER);
        if (SystemInfo.isWindows) {
            // 给吸附到屏幕四角的工作台保留终端和标签栏的高度。
            horizontalDock.setMinimumSize(new Dimension(0, 150));
            bottomRightDock.setMinimumSize(new Dimension(0, MIN_MONITOR_DOCK_HEIGHT));
            bottomSplit.setMinimumSize(new Dimension(0, MIN_MONITOR_DOCK_HEIGHT));
        }
        normalBody.add(rightRail, BorderLayout.EAST);
        vertical.setTopComponent(horizontalDock);
        vertical.setResizeWeight(1);
        vertical.setContinuousLayout(true);
        vertical.setBorder(BorderFactory.createEmptyBorder());
        vertical.setOpaque(false);
        vertical.setDividerSize(0);
        JPanel islands = new JPanel(new BorderLayout());
        islands.setOpaque(false);
        islands.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        workspaceCards.setOpaque(false);
        maximizedWorkspace.setOpaque(false);
        workspaceCards.add(vertical, "normal");
        maximizedSplit.setName("workspace.maximizedSplit");
        maximizedSplit.setRightComponent(maximizedWorkspace);
        maximizedSplit.setResizeWeight(0);
        maximizedSplit.setContinuousLayout(true);
        maximizedSplit.setBorder(BorderFactory.createEmptyBorder());
        maximizedSplit.setOpaque(false);
        maximizedSplit.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, event -> {
            if (SystemInfo.isWindows && maximizedSplit.isLayingOut()) return;
            if (!layingOutTools && rightToolMaximized && sidebarVisible && maximizedSplit.getDividerLocation() > 0) {
                sidebarWidth = maximizedSplit.getDividerLocation();
                toolLayout.sidebar = sidebarWidth; saveLayoutTimer.restart();
            }
        });
        workspaceCards.add(maximizedSplit, "maximizedTool");
        islands.add(workspaceCards);
        normalBody.add(islands, BorderLayout.CENTER);
        status = new SwingStatusBar(this::text, com.jlshell.core.support.RecentApplicationLogs.shared());
        status.sources(() -> {
            Object id = viewTabs.get(tabs.getSelectedComponent());
            return tabViews.get(id) instanceof SwingSessionView session ? session.statusInfo() : null;
        }, () -> tabViews.values().stream().filter(SwingSessionView.class::isInstance)
                .map(SwingSessionView.class::cast).map(SwingSessionView::activeTransfer)
                .filter(java.util.Objects::nonNull).toList());
        normalBody.add(status, BorderLayout.SOUTH);
        frame.setContentPane(root);
        if (SystemInfo.isWindows) {
            frame.addPropertyChangeListener("graphicsConfiguration", event -> SwingUtilities.invokeLater(() -> {
                if (!frame.isDisplayable()) return;
                // Metrics for the same logical font can differ after moving between monitors.
                for (Component part : List.of(mainToolbar, sidebar, welcome, status)) SwingTheme.invalidateMetrics(part);
                updateTreeRowHeight();
                frame.validate();
                frame.repaint();
            }));
        }
        backdrop.setWindowBars(mainToolbar, status);
        WindowsWorkbenchBorder.install(frame);
        frame.setMinimumSize(minimumWindowSize(SystemInfo.isWindows));
        Rectangle screen = frame.getGraphicsConfiguration().getBounds();
        Insets screenInsets = Toolkit.getDefaultToolkit().getScreenInsets(frame.getGraphicsConfiguration());
        Dimension usable = new Dimension(screen.width - screenInsets.left - screenInsets.right, screen.height - screenInsets.top - screenInsets.bottom);
        frame.setSize(restoredWindowSize(texts.get(WINDOW_SIZE_SETTING), usable));
        lastSavedWindowSize = frame.getSize();
        frame.setLocationRelativeTo(null);
        frame.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) {
                if (windowSizeReady && frame.isShowing() && (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0) saveWindowSizeTimer.restart();
            }
        });
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("permanentFocusOwner", groupFocus);

    }

    private JTabbedPane createTabGroup() {
        JTabbedPane group = new IslandTabbedPane();
        group.setOpaque(false);
        group.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        group.setMinimumSize(new Dimension(100, 80));
        group.putClientProperty("JLShell.emptyGroupText", text("tab.emptyGroup"));
        JButton more = button(WorkbenchIcon.Kind.MORE, "tab.groupMenu", () -> {
            Object id = viewTabs.get(group.getSelectedComponent());
            if (id != null) showTabContext(id, group, new Point(Math.max(0, group.getWidth() - 230), 30));
        });
        JButton closeEmpty = new JButton(text("tab.closeEmptyGroup"), new WorkbenchIcon(WorkbenchIcon.Kind.CLOSE));
        closeEmpty.setName("workspace.closeEmptyGroup");
        closeEmpty.putClientProperty("JButton.buttonType", "toolBarButton");
        closeEmpty.setToolTipText(text("tab.closeEmptyGroup"));
        closeEmpty.getAccessibleContext().setAccessibleName(text("tab.closeEmptyGroup"));
        closeEmpty.addActionListener(event -> closeEmptyGroup(group));
        JPanel trailing = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        trailing.setOpaque(false);
        trailing.add(more);
        trailing.add(closeEmpty);
        more.setVisible(false);
        group.putClientProperty("JTabbedPane.trailingComponent", trailing);
        group.addChangeListener(event -> {
            boolean empty = group.getTabCount() == 0;
            more.setVisible(!empty);
            closeEmpty.setVisible(empty);
            trailing.revalidate();
            if (!selectingTab) activateGroup(group, true);
        });
        var drag = new TabDragController(group, host -> {
            selectTab(viewTabs.get(host));
            actions.selectTab().accept(viewTabs.get(host));
        }, (host, position) -> actions.reorder().accept(viewTabs.get(host), orderedHosts().indexOf(host)),
                (host, position) -> moveTabLocally(group, host, position), (host, rootPoint) -> {
                    Point point = SwingUtilities.convertPoint(frame.getLayeredPane(), rootPoint, workspaceSplits);
                    WorkspaceSplitLayout.DropLocation drop = workspaceSplits.dropLocation(point);
                    if (drop == null) return false;
                    JTabbedPane destination = drop.group();
                    boolean splitSourceGroup = drop.side() != WorkspaceSplitLayout.DropSide.CENTER && destination == group;
                    if (drop.side() == WorkspaceSplitLayout.DropSide.CENTER) {
                        if (destination == group) return false;
                        transferTab(host, group, destination);
                    } else {
                        int orientation = drop.side() == WorkspaceSplitLayout.DropSide.LEFT
                                || drop.side() == WorkspaceSplitLayout.DropSide.RIGHT
                                ? JSplitPane.HORIZONTAL_SPLIT : JSplitPane.VERTICAL_SPLIT;
                        boolean newGroupFirst = drop.side() == WorkspaceSplitLayout.DropSide.LEFT
                                || drop.side() == WorkspaceSplitLayout.DropSide.TOP;
                        JTabbedPane splitTarget = workspaceSplits.split(destination, orientation, newGroupFirst);
                        transferTab(host, group, splitTarget);
                        destination = splitTarget;
                    }
                    activateGroup(destination, true);
                    // Splitting a group's only tab still leaves the original pane as the other side of the split.
                    if (!splitSourceGroup) pruneEmptyGroup(group);
                    actions.reorder().accept(viewTabs.get(host), orderedHosts().indexOf(host));
                    return true;
                }, rootPoint -> {
                    Point point = SwingUtilities.convertPoint(frame.getLayeredPane(), rootPoint, workspaceSplits);
                    WorkspaceSplitLayout.DropLocation drop = workspaceSplits.dropLocation(point);
                    if (drop == null || drop.side() == WorkspaceSplitLayout.DropSide.CENTER) return null;
                    return SwingUtilities.convertRectangle(workspaceSplits, drop.preview(), frame.getLayeredPane());
                });
        tabDrags.put(group, drag);
        group.addMouseListener(new MouseAdapter() {
            private boolean popupShown;
            public void mousePressed(MouseEvent event) {
                popupShown = false;
                if (SwingUtilities.isLeftMouseButton(event) && group.getTabCount() == 0) activateGroup(group, false);
                if (isPopupRequest(event)) { popup(event); popupShown = true; }
            }
            public void mouseReleased(MouseEvent event) {
                if (!popupShown && isPopupRequest(event)) popup(event);
                popupShown = false;
            }
            private void popup(MouseEvent event) {
                int index = group.indexAtLocation(event.getX(), event.getY());
                if (index >= 0) showTabContext(viewTabs.get(group.getComponentAt(index)), group, event.getPoint());
            }
        });
        return group;
    }

    private void activateGroup(JTabbedPane group, boolean notify) {
        tabs = group;
        if (toolStripe == null) return; // 构造初始空标签组时尚未安装工作台控件。
        syncToolWindow(); updateSessionSelector();
        Object id = viewTabs.get(group.getSelectedComponent());
        if (id != null && !(id instanceof ProgramTab page && page.restoring())) pendingLayout = null;
        if (notify && id != null) actions.selectTab().accept(id);
    }

    private JTabbedPane groupFor(Component host) {
        return host == null ? null : (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, host);
    }

    private List<Component> orderedHosts() {
        var order = new ArrayList<Component>();
        for (JTabbedPane group : workspaceSplits.groups()) {
            for (int i = 0; i < group.getTabCount(); i++) order.add(group.getComponentAt(i));
        }
        return order;
    }

    private String text(String key) { return texts.getOrDefault(key, key); }

    private void configureWindowHeader() {
        // OpenJDK 的完整窗口内容 + FlatLaf 原生按钮占位，与 IDEA 的一体化 header 对齐。
        var pane = frame.getRootPane();
        pane.putClientProperty(com.formdev.flatlaf.FlatClientProperties.FULL_WINDOW_CONTENT, true);
        pane.putClientProperty(com.formdev.flatlaf.FlatClientProperties.TITLE_BAR_SHOW_TITLE, false);
        pane.putClientProperty(com.formdev.flatlaf.FlatClientProperties.TITLE_BAR_SHOW_ICON, false);
        if (com.formdev.flatlaf.util.SystemInfo.isMacOS) {
            pane.putClientProperty("apple.awt.fullWindowContent", true);
            pane.putClientProperty("apple.awt.transparentTitleBar", true);
            pane.putClientProperty("apple.awt.windowTitleVisible", false);
            // Leave spacing unset: FlatLaf's medium/large options add padding around traffic lights.
        }
    }

    private JPanel buildMainToolbar() {
        mainToolbar.setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 4));
        mainToolbar.setPreferredSize(new Dimension(0, 34));
        JPanel identity = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        identity.setOpaque(false);
        JPanel macButtons = new JPanel();
        macButtons.putClientProperty(com.formdev.flatlaf.FlatClientProperties.FULL_WINDOW_CONTENT_BUTTONS_PLACEHOLDER, "mac horizontal");
        macButtons.setOpaque(false);
        identity.add(macButtons);
        identity.add(menuButton);
        projects.putClientProperty("JButton.buttonType", "toolBarButton");
        projects.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 22));
        projects.setHorizontalAlignment(SwingConstants.LEFT);
        projects.setIconTextGap(6);
        projects.setFocusable(false);
        projects.addActionListener(event -> showProjectPopup());
        identity.add(projects);
        headerMenus.setOpaque(false);
        identity.add(headerMenus);
        headerActions.setOpaque(false);
        focusedTitle.setOpaque(false);
        focusedTitle.setVisible(false);
        connectionName.setForeground(SwingTheme.color("secondary"));
        connectionName.putClientProperty("JButton.buttonType", "toolBarButton");
        connectionName.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 22));
        connectionName.setFocusable(false);
        connectionName.setToolTipText(text("workspace.openSessions"));
        connectionName.getAccessibleContext().setAccessibleName(text("workspace.openSessions"));
        connectionName.addActionListener(event -> showSessionPopup());
        connectionName.setText(text("workspace.noOpenSessions"));
        connectionName.setEnabled(false);
        terminalFocusButton.setName("workspace.terminalFocus");
        terminalFocusButton.setPreferredSize(new Dimension(28, 28));
        terminalFocusButton.setFocusable(false);
        terminalFocusButton.addActionListener(event -> setTerminalFocusMode(!isTerminalFocusMode()));
        terminalFocusButton.setVisible(false);
        updateFocusHint();
        headerActions.add(connectionName);
        headerActions.add(terminalFocusButton);
        headerActions.add(settingsButton);
        headerActions.add(WindowHeaderSupport.buttonsPlaceholder("win", 12));
        mainToolbar.add(identity, BorderLayout.WEST);
        mainToolbar.add(focusedTitle, BorderLayout.CENTER);
        mainToolbar.add(headerActions, BorderLayout.EAST);
        mainToolbar.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) { updateHeaderMenuVisibility(); }
        });
        // Honor the user's macOS title-bar double-click preference through AppKit.
        if (!WindowHeaderSupport.usesNativeMacTitleBar(frame)) {
            mainToolbar.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent event) {
                    if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)) {
                        frame.setExtendedState(frame.getExtendedState() == JFrame.NORMAL ? JFrame.MAXIMIZED_BOTH : JFrame.NORMAL);
                    }
                }
            });
        }
        WindowHeaderSupport.installDragSupport(frame, mainToolbar);
        return mainToolbar;
    }

    private JPanel stripeColumn() {
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        column.setOpaque(false);
        return column;
    }

    private void addStripe(JPanel column, JButton button) {
        button.setPreferredSize(new Dimension(30, 30));
        button.setMaximumSize(new Dimension(30, 30));
        button.setAlignmentX(Component.CENTER_ALIGNMENT);
        column.add(button);
        column.add(Box.createVerticalStrut(8));
    }

    private JPanel buildRail() {
        JPanel rail = new JPanel(new BorderLayout());
        rail.setOpaque(false);
        rail.setPreferredSize(new Dimension(36, 0));
        JPanel top = new JPanel(new BorderLayout(0, ProgramToolStripe.GAP));
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(4, 3, 0, 3));
        projectStripe.setName("workspace.connectionStripe");
        projectStripe.setSelected(connectionsVisible);
        top.add(projectStripe, BorderLayout.NORTH);
        top.add(programStripe, BorderLayout.CENTER);
        rail.add(top, BorderLayout.CENTER);
        rail.setName("workspace.leftStripe");
        leftBottomStripe.setName("workspace.bottomLeftStripe");
        leftBottomStripe.setBorder(BorderFactory.createEmptyBorder(0, 3, 0, 3));
        rail.add(leftBottomStripe, BorderLayout.SOUTH);
        return rail;
    }

    private void buildSidebar() {
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.setBorder(SystemInfo.isWindows ? BorderFactory.createEmptyBorder(4, 12, 2, 8)
                : BorderFactory.createEmptyBorder(0, 10, 0, 4));
        JLabel heading = new JLabel(text("sidebar.connections"));
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        heading.setHorizontalTextPosition(SwingConstants.LEFT);
        heading.setIconTextGap(2);
        header.add(heading);
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 2));
        tools.setOpaque(false);
        tools.add(sidebarButton(WorkbenchIcon.Kind.ADD, "action.newConnection", actions.create()));
        tools.add(sidebarButton(WorkbenchIcon.Kind.FOCUS, "sidebar.focus", this::focusSelection));
        if (!SystemInfo.isWindows) {
            tools.add(sidebarButton(WorkbenchIcon.Kind.EXPAND_ALL, "sidebar.expandAll", this::expandAll));
            tools.add(sidebarButton(WorkbenchIcon.Kind.COLLAPSE_ALL, "sidebar.collapseAll", this::collapseAll));
        }
        JButton more = sidebarButton(WorkbenchIcon.Kind.MORE, "menu.main", () -> {});
        more.addActionListener(event -> {
            var rows = new ArrayList<IdeaListPopup.Row>();
            rows.add(new IdeaListPopup.Row(text("sidebar.sortBy"), null, null, "", null, true, sortRows(), null));
            if (SystemInfo.isWindows) {
                rows.add(IdeaListPopup.Row.action(text("sidebar.expandAll"), new WorkbenchIcon(WorkbenchIcon.Kind.EXPAND_ALL), "", null, this::expandAll));
                rows.add(IdeaListPopup.Row.action(text("sidebar.collapseAll"), new WorkbenchIcon(WorkbenchIcon.Kind.COLLAPSE_ALL), "", null, this::collapseAll));
            }
            Collections.addAll(rows,
                    com.jlshell.ui.swing.idea.IdeaListPopup.Row.action(text("sidebar.newFolder"), new WorkbenchIcon(WorkbenchIcon.Kind.FOLDER), "", null, actions.folder()),
                    com.jlshell.ui.swing.idea.IdeaListPopup.Row.action(text("action.editConnection"), null, "", null, actions.edit()),
                    com.jlshell.ui.swing.idea.IdeaListPopup.Row.action(text("action.deleteConnection"), null, "", null, actions.delete()),
                    com.jlshell.ui.swing.idea.IdeaListPopup.Row.action(text("action.refresh"), null, "", "", actions.refresh()),
                    com.jlshell.ui.swing.idea.IdeaListPopup.Row.action(text("project.menu.manage"), new WorkbenchIcon(WorkbenchIcon.Kind.PROJECT), "", null, actions.projects()));
            var popup = new com.jlshell.ui.swing.idea.IdeaListPopup(rows, 300, false, "");
            popup.show(more, 0, more.getHeight());
        });
        tools.add(more);
        tools.add(sidebarButton(WorkbenchIcon.Kind.HIDE, "sidebar.toggle", actions.toggleSidebar()));
        header.add(tools, BorderLayout.EAST);
        top.add(header, BorderLayout.NORTH);
        WorkbenchControls.search(search, text("sidebar.search.prompt"));
        if (SystemInfo.isWindows) {
            search.putClientProperty("JComponent.roundRect", null);
            IdeaFormStyle.apply(search);
        }
        search.setName("connections.search");
        search.getAccessibleContext().setAccessibleName(text("sidebar.search.prompt"));
        JPanel searchBar = new JPanel(new BorderLayout());
        searchBar.setOpaque(false);
        searchBar.setBorder(SystemInfo.isWindows ? BorderFactory.createEmptyBorder(2, 12, 8, 12)
                : BorderFactory.createEmptyBorder(2, 8, 4, 8));
        searchBar.add(search);
        search.getInputMap().put(KeyStroke.getKeyStroke("ESCAPE"), "clearSearch");
        search.getActionMap().put("clearSearch", new AbstractAction() {
            public void actionPerformed(java.awt.event.ActionEvent event) {
                clearConnectionSearch();
                tree.requestFocusInWindow();
            }
        });
        top.add(searchBar, BorderLayout.SOUTH);
        sidebar.setOpaque(false);
        tree.setOpaque(false);
        tree.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent event) {
                updateConnectionHover(connectionRowAt(event));
            }
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override public void mouseExited(MouseEvent event) { updateConnectionHover(null); }
        });
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setLargeModel(true);
        tree.setDragEnabled(true);
        tree.setDropMode(DropMode.ON_OR_INSERT);
        tree.setTransferHandler(new SidebarTransferHandler());
        updateTreeRowHeight();
        tree.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
        tree.setCellRenderer(new DefaultTreeCellRenderer() {
            { putClientProperty("html.disable", true); setIconTextGap(6); }
            @Override public void updateUI() {
                super.updateUI();
                if (SystemInfo.isWindows) setUI(new WindowsTreeLabelUI(tree));
            }
            @Override public void setBounds(int x, int y, int width, int height) {
                // CellRendererPane 给出节点缩进后的实际 x；限制标签宽度，让 JLabel 原生绘制省略号。
                // 不改变树节点的名称、首选宽度及命中范围，缩放侧栏时也无需重建树模型。
                int available = tree.getWidth() - tree.getInsets().right - x;
                super.setBounds(x, y, tree.getWidth() > 0 && x >= 0 ? Math.min(width, Math.max(0, available)) : width, height);
            }
            private final Icon folderIcon = new WorkbenchIcon(WorkbenchIcon.Kind.FOLDER);
            private final javax.swing.border.Border rowBorder = BorderFactory.createEmptyBorder(2, 0, 2, 4);
            private SidebarItem renderedItem;
            private List<String> tags = List.of();
            private Font badgeBase, badge;

            private Font badgeFont() {
                if (badgeBase != getFont()) {
                    badgeBase = getFont();
                    badge = badgeBase.deriveFont(Math.max(10f, badgeBase.getSize2D() - 2));
                }
                return badge;
            }
            @Override public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                if (tags != null && !tags.isEmpty()) {
                    FontMetrics metrics = getFontMetrics(badgeFont());
                    for (int i = 0; i < Math.min(2, tags.size()); i++) size.width += metrics.stringWidth(tags.get(i)) + 18;
                }
                return size;
            }

            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (tags.isEmpty()) return;
                int x = super.getPreferredSize().width + 3;
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setFont(badgeFont());
                    var fm = g.getFontMetrics();
                    int h = fm.getHeight() + 3, y = (getHeight() - h) / 2;
                    for (int i = 0; i < Math.min(2, tags.size()); i++) {
                        String tag = tags.get(i);
                        int w = fm.stringWidth(tag) + 12;
                        if (x + w > getWidth()) break;
                        Color accent = UIManager.getColor("Component.focusColor");
                        g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 36));
                        g.fillRoundRect(x, y, w, h, h, h);
                        g.setColor(getForeground());
                        g.drawString(tag, x + 6, y + fm.getAscent() + 1);
                        x += w + 6;
                    }
                } finally { g.dispose(); }
            }
            @Override public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
                                                         boolean leaf, int row, boolean focus) {
                Object data = ((DefaultMutableTreeNode) value).getUserObject();
                renderedItem = data instanceof SidebarItem item ? item : null;
                // 默认渲染器会将节点转为字符串，直接传显示名可避免每帧格式化整个连接记录。
                super.getTreeCellRendererComponent(tree, renderedItem == null ? "" : renderedItem.displayName(),
                        selected, expanded, leaf, row, focus);
                setFont(tree.getFont());
                setBackgroundNonSelectionColor(null);
                setBorder(rowBorder);
                tags = List.of();
                if (renderedItem instanceof SidebarItem.ConnectionItem connection) {
                    setIcon(connectionIcon(connection.id()));
                    var profile = profilesById.get(connection.id());
                    if (profile != null) tags = profile.tags();
                } else setIcon(renderedItem == null ? null : folderIcon);
                return this;
            }

            // JTree 收到悬停事件才查询当前行的提示。拖动侧栏时无需逐行拼 HTML 或重新注册提示监听器。
            @Override public String getToolTipText() {
                if (renderedItem == null) return null;
                StringBuilder tip = new StringBuilder("<html><div width='300'>").append(escapeTip(renderedItem.displayName()));
                if (renderedItem instanceof SidebarItem.ConnectionItem connection) {
                    var os = systems.getOrDefault(connection.id(), ConnectionSystem.UNKNOWN);
                    if (!os.label().isBlank()) tip.append(" · ").append(os.label());
                    tip.append("<br>").append(escapeTip(connection.summary()));
                    if (!tags.isEmpty()) tip.append("<br>#").append(escapeTip(String.join("  #", tags)));
                }
                return tip.append("</div></html>").toString();
            }
        });
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeSelectionListener(event -> {
            List<SidebarItem> selection = selectedItems();
            actions.select().accept(selection);
            runButton.setEnabled(selection.stream().anyMatch(SidebarItem.ConnectionItem.class::isInstance));
        });
        runButton.setEnabled(false);
        tree.addTreeExpansionListener(new TreeExpansionListener() {
            public void treeExpanded(TreeExpansionEvent event) { change(event, true); }
            public void treeCollapsed(TreeExpansionEvent event) { change(event, false); }
            private void change(TreeExpansionEvent event, boolean expanded) {
                if (rebuilding || !search.getText().isBlank()) return;
                var node = (DefaultMutableTreeNode) event.getPath().getLastPathComponent();
                if (node.getUserObject() instanceof SidebarItem.FolderItem folder) {
                    if (expanded) collapsed.remove(folder.id()); else collapsed.add(folder.id());
                    actions.collapsed().accept(Set.copyOf(collapsed));
                }
            }
        });
        searchDelay.setRepeats(false);
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { searchDelay.restart(); }
            public void removeUpdate(DocumentEvent event) { searchDelay.restart(); }
            public void changedUpdate(DocumentEvent event) { searchDelay.restart(); }
        });
        var contextMouse = new MouseAdapter() {
            public void mouseClicked(MouseEvent event) {
                if (event.getSource() == tree && SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 2
                        && connectionRowAt(event) != null) connectSelection();
            }
            public void mousePressed(MouseEvent event) { popup(event); }
            public void mouseReleased(MouseEvent event) { popup(event); }
            private void popup(MouseEvent event) {
                if (!event.isPopupTrigger()) return;
                TreePath path = event.getSource() == tree ? connectionRowAt(event) : null;
                if (path == null) {
                    tree.clearSelection();
                    actions.context().accept(null, specs -> SwingUtilities.invokeLater(() -> {
                        if (event.getComponent().isShowing() && tree.isSelectionEmpty())
                            popupMenu(specs).show(event.getComponent(), event.getX(), event.getY());
                    }));
                    return;
                }
                if (!tree.isPathSelected(path)) tree.setSelectionPath(path);
                var node = (DefaultMutableTreeNode) path.getLastPathComponent();
                if (node.getUserObject() instanceof SidebarItem item) actions.context().accept(item,
                        specs -> SwingUtilities.invokeLater(() -> {
                            if (tree.isShowing() && tree.isPathSelected(path)) popupMenu(specs).show(tree, event.getX(), event.getY());
                        }));
            }
        };
        tree.addMouseListener(contextMouse);
        tree.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "connect");
        tree.getActionMap().put("connect", new AbstractAction() {
            public void actionPerformed(java.awt.event.ActionEvent event) { connectSelection(); }
        });
        JScrollPane scroll = new JScrollPane(tree);
        scroll.getViewport().addMouseListener(contextMouse);
        scroll.setName("workspace.connectionTree");
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        connectionSection.setName("workspace.connections");
        connectionSection.add(top, BorderLayout.NORTH);
        connectionSection.setMinimumSize(new Dimension(0, 156));
        connectionSection.add(scroll, BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        footer.setBorder(SystemInfo.isWindows ? BorderFactory.createEmptyBorder(4, 12, 12, 12)
                : BorderFactory.createEmptyBorder(4, 8, 8, 8));
        runButton.setName("workspace.connect");
        runButton.setText(text("action.connect"));
        runButton.setHorizontalAlignment(SwingConstants.LEFT);
        WorkbenchControls.action(runButton, false);
        if (SystemInfo.isWindows) runButton.putClientProperty("JButton.buttonType", null);
        runButton.setMargin(new Insets(5, 10, 5, 10));
        runButton.setPreferredSize(new Dimension(0, 32));
        footer.add(runButton);
        connectionSection.add(footer, BorderLayout.SOUTH);

        programNavigation.setName("workspace.programNavigation");
        programNavigation.setPluginContent(true);
        programNavigation.setOpaque(false);
        programNavigation.setMinimumSize(new Dimension(0, 92));
        programNavigation.setPreferredSize(new Dimension(0, 230));
        sidebarSections.setName("workspace.sidebarSections");
        sidebarSections.setBorder(BorderFactory.createEmptyBorder());
        sidebarSections.setOpaque(false);
        sidebarSections.setContinuousLayout(true);
        sidebarSections.setResizeWeight(0.67);
        sidebarSections.setDividerSize(0);
        sidebarSections.setEnabled(false);
        sidebarSections.setTopComponent(connectionSection);
        sidebarSections.setBottomComponent(null);
        sidebar.add(sidebarSections, BorderLayout.CENTER);
    }

    private JPanel buildWelcome() {
        welcome.setName("welcome.page");
        // The enclosing IslandPanel already paints the canvas, including its native backdrop.
        welcome.setOpaque(false);
        JPanel content = new JPanel(new BorderLayout(0, 24)); content.setOpaque(false);
        content.setName("welcome.content");
        boolean windows = SystemInfo.isWindows;
        JPanel hero = new JPanel(new BorderLayout(0, windows ? 20 : 22)); hero.setOpaque(false);
        JPanel brand = new JPanel(new BorderLayout(windows ? 12 : 18, 0)); brand.setOpaque(false);
        brand.add(new JLabel(new SwingBrandIcon(windows ? 52 : 60)), BorderLayout.WEST);
        JPanel titles = new JPanel(); titles.setOpaque(false); titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(text("welcome.title"));
        title.setFont(title.getFont().deriveFont(Font.BOLD, windows ? title.getFont().getSize2D() * 2 : 34f));
        titles.add(title); titles.add(Box.createVerticalStrut(windows ? 0 : 5));
        titles.add(welcomeSectionLabel(text("welcome.subtitle")));
        brand.add(titles); hero.add(brand, BorderLayout.NORTH);
        JButton create = welcomeCreate;
        create.setText(text("action.newConnection")); create.setName("welcome.create");
        WorkbenchControls.action(create, true);
        create.setFont(create.getFont().deriveFont(Font.BOLD));
        create.setMargin(windows ? new Insets(7, 16, 7, 16) : new Insets(10, 22, 10, 22));
        create.addActionListener(event -> actions.create().run());
        welcomeFolder.setText(text("sidebar.newFolder"));
        welcomeFolder.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.FOLDER));
        welcomeFolder.setName("welcome.folder");
        WorkbenchControls.action(welcomeFolder, false);
        welcomeFolder.setMargin(windows ? new Insets(7, 14, 7, 14) : new Insets(10, 16, 10, 16));
        welcomeFolder.addActionListener(event -> actions.folder().run());
        if (windows) {
            create.putClientProperty("JButton.buttonType", null);
            welcomeFolder.putClientProperty("JButton.buttonType", null);
            welcomeTools.add(create);
            welcomeTools.add(welcomeFolder);
            hero.add(welcomeTools);
        } else {
            JPanel introduction = new JPanel(); introduction.setOpaque(false); introduction.setLayout(new BoxLayout(introduction, BoxLayout.Y_AXIS));
            JLabel tagline = new JLabel(text("welcome.tagline")); tagline.setFont(tagline.getFont().deriveFont(Font.PLAIN,18f));
            tagline.setAlignmentX(Component.LEFT_ALIGNMENT); introduction.add(tagline); introduction.add(Box.createVerticalStrut(20));
            JPanel actionsRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0)); actionsRow.setOpaque(false);
            actionsRow.setBorder(BorderFactory.createEmptyBorder(0,-10,0,0)); actionsRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            actionsRow.add(create);
            actionsRow.add(welcomeFolder);
            introduction.add(actionsRow);
            welcomeTools.setOpaque(false);
            welcomeTools.setBorder(BorderFactory.createEmptyBorder(8, -10, 0, 0));
            welcomeTools.setAlignmentX(Component.LEFT_ALIGNMENT);
            welcomeTools.setVisible(false);
            introduction.add(welcomeTools);
            hero.add(introduction);
        }
        content.add(hero, BorderLayout.NORTH);

        JPanel lists = new JPanel(new GridLayout(1, 2, 18, 18)); lists.setOpaque(false);
        lists.add(welcomeList(text("welcome.recentConnections"), recent));
        lists.add(welcomeList(text("welcome.favorites"), favorites));
        content.add(lists);
        JPanel footer = new JPanel(new BorderLayout(0, 12)); footer.setOpaque(false);
        JPanel shortcuts = windows ? new WelcomeStrip(24) : new JPanel(new FlowLayout(FlowLayout.LEFT, 20, 0));
        shortcuts.setOpaque(false);
        if (!windows) shortcuts.setBorder(BorderFactory.createEmptyBorder(0,-20,0,0));
        String mod = com.formdev.flatlaf.util.SystemInfo.isMacOS ? "⌘" : "Ctrl";
        shortcuts.add(welcomeSectionLabel(text("welcome.help.newConnection").replace("{0}", mod)));
        shortcuts.add(welcomeSectionLabel(text("welcome.help.refreshConnections").replace("{0}", mod)));
        footer.add(shortcuts);
        if (windows) shortcuts.add(welcomeSectionLabel(text("welcome.help.doubleClick")));
        else footer.add(welcomeSectionLabel(text("welcome.help.doubleClick")), BorderLayout.SOUTH);
        content.add(footer, BorderLayout.SOUTH);

        class Canvas extends JPanel implements Scrollable {
            Canvas() { super(null); setOpaque(false); add(content); }
            private int contentWidth() {
                int available = getParent() == null ? getWidth() : getParent().getWidth();
                return Math.min(windows ? 760 : 840, Math.max(220, available - 64));
            }
            private int contentHeight() {
                boolean narrow = contentWidth() < 580;
                if (windows) {
                    ((WelcomeStrip) welcomeTools).measureAt(contentWidth());
                    ((WelcomeStrip) shortcuts).measureAt(contentWidth());
                }
                ((GridLayout)lists.getLayout()).setColumns(narrow ? 1 : 2);
                ((GridLayout)lists.getLayout()).setRows(narrow ? 2 : 1);
                int fixed = hero.getPreferredSize().height + footer.getPreferredSize().height + 48;
                // Let the two connection lists use their own scrolling before we
                // scroll the entire welcome page on shorter laptop displays.
                int viewport = getParent() == null ? 0 : getParent().getHeight();
                int listHeight = narrow ? 500 : viewport > 0 ? Math.clamp(viewport - fixed - 64, 220, 320) : 320;
                // Stacked lists should each fit three 64px connections plus their header.
                if (windows) listHeight = narrow ? 2 * 260 + 18 : Math.min(listHeight, 248);
                return fixed + listHeight;
            }
            @Override public void doLayout() {
                int width = contentWidth(), height = contentHeight();
                int spare = getHeight() - height;
                content.setBounds(Math.max(20, (getWidth()-width)/2), Math.max(32, windows ? spare * 2 / 5 : spare / 3), width, height);
                content.doLayout();
            }
            @Override public Dimension getPreferredSize() { return new Dimension(0, contentHeight()+64); }
            public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
            public int getScrollableUnitIncrement(Rectangle r,int o,int d) { return 24; }
            public int getScrollableBlockIncrement(Rectangle r,int o,int d) { return Math.max(24,r.height-24); }
            public boolean getScrollableTracksViewportWidth() { return true; }
            public boolean getScrollableTracksViewportHeight() { return getParent()!=null && getPreferredSize().height<=getParent().getHeight(); }
        }
        welcome.add(welcomeScroll(new Canvas()));
        return welcome;
    }

    private JScrollPane welcomeScroll(JComponent view) {
        JScrollPane scroll = new JScrollPane(view);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return scroll;
    }

    private void updateWelcomeGlass(Map<String, Color> actionStyle) {
        welcomeFolder.putClientProperty(FlatClientProperties.STYLE, actionStyle);
        for (Component child : welcomeTools.getComponents()) {
            if (child instanceof JButton button && button != welcomeCreate)
                button.putClientProperty(FlatClientProperties.STYLE, actionStyle);
        }
    }

    public record ProgramTool(String id, String title, WorkbenchOptions options, Runnable open) {
        public ProgramTool(String id, String title, Runnable open) {
            this(id, title, WorkbenchOptions.LEGACY, open);
        }
    }

    private WorkbenchOptions optionsFor(String id) {
        return programOptions.getOrDefault(id, WorkbenchOptions.LEGACY);
    }

    private WorkbenchIcon programIcon(String id) {
        try {
            return new WorkbenchIcon(WorkbenchIcon.Kind.valueOf(optionsFor(id).icon().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unsupported) {
            return new WorkbenchIcon(WorkbenchIcon.Kind.PLUGIN);
        }
    }

    public void setWelcomeTools(List<ProgramTool> tools) {
        int fixed = SystemInfo.isWindows ? 2 : 0;
        while (welcomeTools.getComponentCount() > fixed) welcomeTools.remove(fixed);
        programOptions.clear();
        var shortcuts = new ArrayList<JToggleButton>();
        tools.stream().sorted(Comparator.comparingInt((ProgramTool tool) -> tool.options().order())
                .thenComparing(ProgramTool::id)).forEach(tool -> {
            programOptions.put(tool.id(), tool.options());
            String title = tool.title();
            Runnable open = tool.open();
            var icon = programIcon(tool.id());
            JButton button = new JButton(title, icon);
            button.putClientProperty("html.disable", true);
            if (!SystemInfo.isWindows) button.putClientProperty("JButton.buttonType", "roundRect");
            button.putClientProperty(FlatClientProperties.STYLE, welcomeFolder.getClientProperty(FlatClientProperties.STYLE));
            button.setMargin(welcomeFolder.getMargin());
            button.setToolTipText(title);
            button.addActionListener(event -> open.run());
            welcomeTools.add(button);
            var shortcut = ProgramToolStripe.shortcut(icon);
            shortcut.setToolTipText(title);
            shortcut.getAccessibleContext().setAccessibleName(title);
            shortcut.putClientProperty("JLShell.programId", tool.id());
            shortcut.addActionListener(event -> {
                pendingLayout = null;
                var page = programPages.get(tool.id());
                if (page != null && page.navigation() != null) {
                    if (page.tabs() != null) {
                        if (tool.id().equals(navigationProgram) && page.tabs().owns(viewTabs.get(tabs.getSelectedComponent()))
                                && activeProgram == null) showProgramNavigation(null);
                        else revealProgramWorkspace(tool.id());
                    } else if (tool.options().exclusive() && !tool.id().equals(activeProgram)) revealProgramWorkspace(tool.id());
                    else if (tool.id().equals(navigationProgram)) showProgramNavigation(null);
                    else if (activeProgram != null && !tool.id().equals(activeProgram)) revealProgramWorkspace(tool.id());
                    else showProgramNavigation(tool.id());
                    return;
                }
                open.run();
                updateProgramStripe();
            });
            shortcuts.add(shortcut);
        });
        welcomeTools.setVisible(SystemInfo.isWindows || !tools.isEmpty());
        programStripe.setShortcuts(shortcuts, text("workspace.plugins"));
        updateProgramStripe();
        welcome.revalidate();
        welcome.repaint();
    }

    private JPanel buildProgramWorkspace() {
        programWorkspace.setName("workspace.program");
        programWorkspace.setOpaque(false);
        programBody.setOpaque(false);
        var header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 5));
        programTitle.putClientProperty("html.disable", true);
        header.add(programTitle, BorderLayout.CENTER);
        var hide = button(WorkbenchIcon.Kind.CLOSE, "workspace.closeProgram", this::hideProgramWorkspace);
        hide.setName("workspace.closeProgram");
        header.add(hide, BorderLayout.EAST);
        programWorkspace.add(header, BorderLayout.NORTH);
        programWorkspace.add(programBody, BorderLayout.CENTER);
        return programWorkspace;
    }

    public void addProgramWorkspace(String id, String title, JComponent content, JComponent navigation) {
        addProgramWorkspace(id, title, content, navigation, page -> {}, page -> {});
    }

    public void addProgramWorkspace(String id, String title, JComponent content, JComponent navigation,
                                    Consumer<ProgramTab> added, Consumer<ProgramTab> removed) {
        addProgramWorkspace(id, title, content, navigation, added, removed, true);
    }

    public boolean hasProgramWorkspace(String id) { return programPages.containsKey(id); }

    public void addProgramWorkspace(String id, String title, JComponent content, JComponent navigation,
                                    Consumer<ProgramTab> added, Consumer<ProgramTab> removed, boolean reveal) {
        if (programPages.containsKey(id)) removeProgramWorkspace(id);
        PluginNotifications.attachAgent(content, id, null, id);
        ProgramTab.Group group = null;
        if (Boolean.TRUE.equals(content.getClientProperty(ProgramTab.Group.TABS))) {
            group = new ProgramTab.Group(id, content, title, programIcon(id), page -> {
                PluginGlass.attach(page.content);
                addTab(page, page.getText(), page.content, page::requestClose, page.tooltip);
                added.accept(page);
                if (page.restoring()) resumeLayout();
            }, page -> {
                setTerminalFocusMode(false);
                selectTab(page);
                actions.selectTab().accept(page);
            }, page -> {
                removeTab(page);
                removed.accept(page);
            }, this::renameProgramTab);
        } else {
            PluginGlass.attach(content);
            programBody.add(content, id);
        }
        programPages.put(id, new ProgramPage(title, content, navigation, group));
        if (navigation != null) {
            PluginGlass.attach(navigation);
            programNavigation.add(navigation, id);
        }
        if (group != null) group.attach();
        if (reveal) revealProgramWorkspace(id);
        else resumeLayout();
    }

    private void renameProgramTab(ProgramTab page) {
        var host = tabHosts.get(page);
        var group = groupFor(host);
        if (group == null) return;
        int index = group.indexOfComponent(host);
        if (index < 0) return;
        group.setTitleAt(index, page.getText());
        if (group.getTabComponentAt(index) instanceof JPanel header && header.getComponent(0) instanceof JLabel label)
            label.setText(page.getText());
        if (group == tabs && tabs.getSelectedComponent() == host) updateSessionSelector();
    }

    public boolean revealProgramWorkspace(String id) {
        ProgramPage page = programPages.get(id);
        if (page == null) return false;
        pendingLayout = null;
        if (page.tabs() != null) {
            if (page.navigation() != null) showProgramNavigation(id);
            else if (optionsFor(navigationProgram).exclusive()) showProgramNavigation(null);
            page.tabs().reveal();
            return true;
        }
        if (id.equals(activeProgram)) return true;
        setTerminalFocusMode(false);
        terminalFocusButton.setVisible(false);
        if (activeProgram == null) {
            restoreMaximizedTool = rightToolMaximized;
            if (rightToolMaximized) updateRightDockWidth(false);
            activeProgram = id;
            vertical.setBottomComponent(null);
            vertical.setDividerSize(0);
            mainSplit.setRightComponent(null);
            mainSplit.setDividerSize(0);
            mainSplit.setEnabled(false);
            fitWindowsSidebar();
        }
        activeProgram = id;
        programTitle.setText(page.title());
        programTitle.setIcon(programIcon(id));
        ((CardLayout) programBody.getLayout()).show(programBody, id);
        if (page.navigation() != null) showProgramNavigation(id);
        else if (optionsFor(navigationProgram).exclusive()) showProgramNavigation(null);
        showWorkspace("program");
        updateProgramStripe();
        root.revalidate();
        root.repaint();
        return true;
    }

    private void showProgramNavigation(String id) {
        navigationProgram = id;
        if (id != null) ((CardLayout) programNavigation.getLayout()).show(programNavigation, id);
        layoutSidebar();
        updateProgramStripe();
    }

    /** Focus mode temporarily folds both lists without changing their individual switches. */
    public void setNavigationFocusMode(boolean enabled) {
        if (enabled) {
            navigationBeforeFocus = navigationProgram;
            showProgramNavigation(null);
        } else {
            if (navigationProgram == null && programPages.containsKey(navigationBeforeFocus))
                showProgramNavigation(navigationBeforeFocus);
            navigationBeforeFocus = null;
        }
    }

    private void layoutSidebar() {
        boolean showConnections = connectionsVisible && !optionsFor(navigationProgram).exclusive();
        projectStripe.setSelected(showConnections && !compactRightDock());
        JComponent top = showConnections ? connectionSection : null;
        JComponent bottom = navigationProgram != null ? programNavigation : null;
        if (sidebarSections.getTopComponent() == top && sidebarSections.getBottomComponent() == bottom) return;
        int available = sidebarSections.getHeight() - sidebarSections.getDividerSize();
        if (sidebarSections.isEnabled() && available > 0 && connectionSection.getHeight() > 0)
            sidebarSplitRatio = (double) connectionSection.getHeight() / available;

        if (sidebarSections.getTopComponent() != top) sidebarSections.setTopComponent(top);
        if (sidebarSections.getBottomComponent() != bottom) sidebarSections.setBottomComponent(bottom);
        boolean both = top != null && bottom != null;
        sidebarSections.setDividerSize(both ? 4 : 0);
        sidebarSections.setEnabled(both);
        sidebarSections.resetToPreferredSizes();
        if (both && sidebarSplitRatio > 0 && sidebarSplitRatio < 1 && sidebarSections.getHeight() > 4)
            sidebarSections.setDividerLocation(sidebarSplitRatio);
        setSidebarContainerVisible(top != null || bottom != null);
        fitWindowsSidebar();
        sidebarSections.revalidate();
        sidebarSections.repaint();
    }

    private void hideProgramWorkspace() {
        if (activeProgram == null) return;
        activeProgram = null;
        updateSessionSelector();
        rightToolMaximized = restoreMaximizedTool && rightToolWindowVisible;
        showWorkspace(tabViews.isEmpty() ? "welcome" : "tabs");
        updateProgramStripe();
        syncToolWindow();
    }

    private void updateProgramStripe() {
        var active = programPages.get(activeProgram);
        for (Component item : programStripe.getComponents()) {
            if (item instanceof JToggleButton button) {
                Object id = button.getClientProperty("JLShell.programId");
                ProgramPage page = programPages.get(id);
                button.setSelected(id.equals(navigationProgram)
                        || (active != null && active.navigation() == null && id.equals(activeProgram))
                        || (active == null && page != null && page.navigation() == null && page.tabs() != null
                        && page.tabs().owns(viewTabs.get(tabs.getSelectedComponent()))));
            }
        }
        programStripe.revalidate();
        programStripe.repaint();
    }

    public boolean removeProgramWorkspace(String id) {
        ProgramPage page = programPages.get(id);
        boolean selected = id.equals(activeProgram) || (activeProgram == null && page != null && page.tabs() != null
                && page.tabs().owns(viewTabs.get(tabs.getSelectedComponent())));
        var retained = new java.util.HashSet<>(programPages.keySet());
        retained.remove(id);
        retainProgramWorkspaces(retained);
        return selected;
    }

    public void retainProgramWorkspaces(Set<String> enabled) {
        for (String id : List.copyOf(programPages.keySet())) {
            if (enabled.contains(id)) continue;
            if (id.equals(navigationBeforeFocus)) navigationBeforeFocus = null;
            if (id.equals(activeProgram)) hideProgramWorkspace();
            if (id.equals(navigationProgram)) showProgramNavigation(null);
            var removed = programPages.remove(id);
            if (removed.tabs() != null) removed.tabs().close();
            PluginGlass.detach(removed.content());
            programBody.remove(removed.content());
            if (removed.navigation() != null) {
                PluginGlass.detach(removed.navigation());
                programNavigation.remove(removed.navigation());
            }
        }
    }

    private void showWorkspace(String name) {
        if (SystemInfo.isWindows) workspace.setSurface("welcome".equals(name) ? "canvas" : "panel");
        ((CardLayout) workspace.getLayout()).show(workspace, name);
    }

    private JLabel welcomeSectionLabel(String value) {
        JLabel label = new JLabel(value); label.setFont(UIManager.getFont("Label.font").deriveFont(Font.PLAIN)); label.setForeground(SwingTheme.color("secondary"));
        WindowsLabelUI.installCanvasLabel(label);
        label.putClientProperty("JLShell.secondaryForeground", true); return label;
    }

    private JPanel welcomeList(String title, JPanel rows) {
        JPanel card = new JPanel(new BorderLayout(0, 14)) {
            private final WelcomeCardPainter background = new WelcomeCardPainter();

            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    boolean glass = WorkbenchGlass.transparency(this) > 0;
                    if (glass) g.setComposite(AlphaComposite.SrcOver);
                    // A fixed dark fill sinks below the canvas over a light desktop.
                    boolean lift = glass && SystemInfo.isWindows && com.formdev.flatlaf.FlatLaf.isLafDark();
                    Color ink = UIManager.getColor("Label.foreground");
                    background.paint(g, getWidth(), getHeight(),
                            lift ? WorkbenchGlass.tint(ink, 94) : WorkbenchGlass.tint(SwingTheme.color("formRaised"), glass ? 76 : 0),
                            glass ? WorkbenchGlass.tint(ink, lift ? 89 : 85)
                                    : SwingTheme.color("border"), SystemInfo.isWindows && !isPaintingForPrint());
                } finally { g.dispose(); }
            }
        };
        card.setOpaque(false); card.setBorder(BorderFactory.createEmptyBorder(18,14,12,14));
        JLabel heading = new JLabel(title);
        WindowsLabelUI.installCanvasLabel(heading);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, SystemInfo.isWindows ? heading.getFont().getSize2D() + 1 : 14f));
        heading.setBorder(BorderFactory.createEmptyBorder(0,4,0,0)); card.add(heading, BorderLayout.NORTH);
        rows.setLayout(new BoxLayout(rows,BoxLayout.Y_AXIS)); rows.setOpaque(false);
        JScrollPane scroll = welcomeScroll(rows);
        scroll.getVerticalScrollBar().setUnitIncrement(24); card.add(scroll); return card;
    }

    public void updateWelcome(List<RecentSessionProfile> sessions, List<FavoriteConnectionProfile> starred) {
        recent.removeAll(); favorites.removeAll();
        var seen = new java.util.HashSet<String>();
        for (var session : sessions) if (seen.add(session.connectionId()))
            recent.add(welcomeRow(session.connectionId(),session.displayName(),session.summary()));
        for (var item : starred) favorites.add(welcomeRow(item.id(),item.displayName(),item.hostInfo()));
        if (recent.getComponentCount()==0) recent.add(welcomeEmpty(text("welcome.noRecentConnections"),WorkbenchIcon.Kind.SSH));
        if (favorites.getComponentCount()==0) favorites.add(welcomeEmpty(text("welcome.noFavorites"),WorkbenchIcon.Kind.PIN));
        recent.revalidate(); favorites.revalidate(); recent.repaint(); favorites.repaint();
    }

    private JComponent welcomeEmpty(String text, WorkbenchIcon.Kind icon) {
        JPanel empty = new JPanel(new BorderLayout(0,12)); empty.setOpaque(false);
        empty.setBorder(BorderFactory.createEmptyBorder(32,8,24,8));
        JLabel symbol = new JLabel(new WorkbenchIcon(icon)); symbol.setHorizontalAlignment(SwingConstants.CENTER);
        JLabel label = SystemInfo.isWindows ? new JLabel(text) : welcomeSectionLabel(text);
        if (SystemInfo.isWindows) WindowsLabelUI.installCanvasLabel(label);
        label.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel copy = new JPanel(new BorderLayout(0,10)); copy.setOpaque(false); copy.add(label, BorderLayout.NORTH);
        String hintText = text(icon == WorkbenchIcon.Kind.PIN ? "welcome.favoriteHint" : "welcome.recentHint");
        int hintWidth = SystemInfo.isWindows ? 164 : 220;
        JLabel hint = welcomeSectionLabel("<html><div style='text-align:center' width='"+hintWidth+"'>"+hintText+"</div></html>");
        hint.setHorizontalAlignment(SwingConstants.CENTER);
        copy.add(hint); empty.add(symbol,BorderLayout.NORTH); empty.add(copy);
        if (SystemInfo.isWindows) {
            empty.setBorder(null);
            JPanel centered = new JPanel(new GridBagLayout());
            centered.setOpaque(false);
            centered.add(empty);
            return centered;
        }
        empty.setMaximumSize(new Dimension(Integer.MAX_VALUE,190));
        return empty;
    }

    private JButton welcomeRow(String id, String name, String summary) {
        JButton row = new JButton() {
            @Override protected void paintComponent(Graphics graphics) {
                if (getModel().isRollover() || getModel().isPressed() || isFocusOwner()) {
                    Graphics2D g = (Graphics2D) graphics.create();
                    try {
                        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        boolean glass = WorkbenchGlass.transparency(this) > 0;
                        if (glass) g.setComposite(AlphaComposite.SrcOver);
                        g.setColor(SwingTheme.color(glass && getModel().isPressed() ? "headerPressed" : "headerHover"));
                        g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                    } finally { g.dispose(); }
                }
                super.paintComponent(graphics);
            }
        };
        row.setLayout(new BorderLayout(12,0)); row.setContentAreaFilled(false); row.setBorderPainted(false);
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(10,10,10,10)); row.setRolloverEnabled(true);
        row.setName("welcome.connection."+id); row.setToolTipText(name+" · "+summary);
        row.getAccessibleContext().setAccessibleName(name+" · "+summary);
        // Decorative children must not become separate mouse targets: the whole row is one button.
        row.add(new JLabel(connectionIcon(id)) {
            @Override public boolean contains(int x, int y) { return false; }
        },BorderLayout.WEST);
        JPanel details=new JPanel(new GridLayout(2,1,0,4)) {
            @Override public boolean contains(int x, int y) { return false; }
        }; details.setOpaque(false);
        JLabel title=new JLabel(name); title.setFont(title.getFont().deriveFont(Font.BOLD));
        WindowsLabelUI.installCanvasLabel(title);
        title.putClientProperty("html.disable", true);
        var welcomeProfile = profilesById.get(id);
        String labels = welcomeProfile == null || welcomeProfile.tags().isEmpty() ? "" : "   ·   #" + String.join("  #", welcomeProfile.tags());
        JLabel subtitle = welcomeSectionLabel(summary + labels);
        subtitle.putClientProperty("html.disable", true);
        details.add(title); details.add(subtitle); row.add(details);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE,64)); row.setPreferredSize(new Dimension(0,64));
        row.addActionListener(event -> profiles.stream().filter(profile -> profile.id().equals(id)).findFirst().ifPresent(actions.connect()));
        MouseAdapter context = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { showContext(event); }
            @Override public void mouseReleased(MouseEvent event) { showContext(event); }
            private void showContext(MouseEvent event) {
                if (!event.isPopupTrigger()) return;
                profiles.stream().filter(profile -> profile.id().equals(id)).findFirst().ifPresent(profile -> {
                    SidebarItem item = new SidebarItem.ConnectionItem(profile.id(), profile.displayName(),
                            profile.connectionType(), profile.summary());
                    actions.select().accept(List.of(item));
                    Point point = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), row);
                    actions.context().accept(item, specs -> SwingUtilities.invokeLater(() -> {
                        if (row.isShowing()) popupMenu(specs).show(row, point.x, point.y);
                    }));
                });
                event.consume();
            }
        };
        installWelcomeContext(row, context);
        return row;
    }

    private static void installWelcomeContext(Component component, MouseAdapter listener) {
        component.addMouseListener(listener);
        if (component instanceof Container parent)
            for (Component child : parent.getComponents()) installWelcomeContext(child, listener);
    }

    private JButton button(WorkbenchIcon.Kind kind, String tooltip, Runnable action) {
        JButton button = new JButton(new WorkbenchIcon(kind));
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setToolTipText(text(tooltip));
        button.getAccessibleContext().setAccessibleName(text(tooltip));
        button.setPreferredSize(new Dimension(28, 28));
        button.setFocusable(false);
        button.addActionListener(event -> action.run());
        return button;
    }

    private JButton sidebarButton(WorkbenchIcon.Kind kind, String tooltip, Runnable action) {
        JButton button = new HeaderButton(new WorkbenchIcon(kind), 6);
        button.setToolTipText(text(tooltip));
        button.getAccessibleContext().setAccessibleName(text(tooltip));
        button.setPreferredSize(new Dimension(28, 28));
        button.setFocusable(false);
        button.addActionListener(event -> action.run());
        return button;
    }

    private JButton railButton(WorkbenchIcon.Kind kind, String tooltip, Runnable action) {
        JButton button = ProgramToolStripe.button(kind);
        button.setToolTipText(text(tooltip));
        button.getAccessibleContext().setAccessibleName(text(tooltip));
        button.addActionListener(event -> action.run());
        return button;
    }

    private List<SidebarItem> selectedItems() {
        TreePath[] paths = tree.getSelectionPaths();
        if (paths == null) return List.of();
        return Arrays.stream(paths).map(path -> ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject())
                .filter(SidebarItem.class::isInstance).map(SidebarItem.class::cast).toList();
    }

    private void connectSelection() {
        selectedItems().stream().filter(SidebarItem.ConnectionItem.class::isInstance).findFirst().ifPresent(item ->
                profiles.stream().filter(profile -> profile.id().equals(item.id())).findFirst().ifPresent(actions.connect()));
    }

    private List<com.jlshell.ui.swing.idea.IdeaListPopup.Row> sortRows() {
        return List.of(
                sortRow("sidebar.sort.custom", "custom"),
                sortRow("sidebar.sort.name", "name"),
                sortRow("sidebar.sort.type", "type"),
                sortRow("sidebar.sort.modifiedNewest", "modified-newest"),
                sortRow("sidebar.sort.modifiedOldest", "modified-oldest"),
                new com.jlshell.ui.swing.idea.IdeaListPopup.Row(text("sidebar.sort.foldersFirst"), null,
                        foldersAlwaysOnTop ? new WorkbenchIcon(WorkbenchIcon.Kind.CHECK) : null,
                        "", null, true, List.of(), () -> {
                    foldersAlwaysOnTop = !foldersAlwaysOnTop;
                    actions.setSetting().accept("ui.sidebar.foldersFirst", Boolean.toString(foldersAlwaysOnTop));
                    rebuildTree();
                })
        );
    }

    private com.jlshell.ui.swing.idea.IdeaListPopup.Row sortRow(String titleKey, String value) {
        return new com.jlshell.ui.swing.idea.IdeaListPopup.Row(text(titleKey), null,
                value.equals(sidebarSort) ? new WorkbenchIcon(WorkbenchIcon.Kind.CHECK) : null,
                "", null, true, List.of(), () -> setSidebarSort(value));
    }

    private void setSidebarSort(String value) {
        sidebarSort = value;
        actions.setSetting().accept("ui.sidebar.sort", value);
        rebuildTree();
    }

    private void expandAll() {
        collapsed.clear();
        actions.collapsed().accept(Set.of());
        rebuilding = true;
        try { for (int row = 0; row < tree.getRowCount(); row++) tree.expandRow(row); }
        finally { rebuilding = false; }
    }

    private void collapseAll() {
        collapsed.clear();
        folders.forEach(folder -> collapsed.add(folder.id()));
        actions.collapsed().accept(Set.copyOf(collapsed));
        rebuilding = true;
        try { for (int row = tree.getRowCount() - 1; row >= 0; row--) tree.collapseRow(row); }
        finally { rebuilding = false; }
    }

    private void focusSelection() {
        // 回调通过活动会话模型异步更新 EDT；不要抢先滚动或聚焦当前旧选择。
        actions.focusActiveConnection().run();
    }

    private Icon connectionIcon(String id) {
        var profile = profilesById.get(id);
        if (profile != null && profile.iconKey().isEmpty() && profile.connectionType() != ConnectionType.SSH
                && profile.connectionType() != ConnectionType.LOCAL_SHELL) {
            return ConnectionIcons.protocol(profile.connectionType(), profile.options().getOrDefault("kind", ""));
        }
        return ConnectionIcons.icon(profile == null ? "" : profile.iconKey(), systems.get(id));
    }

    // JTree.getPathForLocation 只覆盖渲染器。悬停和菜单都按整行命中，排除末行以下的空白。
    private TreePath connectionRowAt(MouseEvent event) {
        if (!tree.contains(event.getPoint())) return null;
        var path = tree.getClosestPathForLocation(event.getX(), event.getY());
        var bounds = path == null ? null : tree.getPathBounds(path);
        return bounds != null && event.getY() >= bounds.y && event.getY() < bounds.y + bounds.height ? path : null;
    }

    private void updateConnectionHover(TreePath path) {
        if (java.util.Objects.equals(path, hoveredConnectionPath)) return;
        TreePath previous = hoveredConnectionPath; hoveredConnectionPath = path;
        for (TreePath changed : new TreePath[]{previous, path}) {
            Rectangle bounds = changed == null ? null : tree.getPathBounds(changed);
            if (bounds != null) tree.repaint(0, bounds.y, tree.getWidth(), bounds.height);
        }
    }

    /** Reveal and select a connection for the currently active session. */
    public void focusConnection(String profileId) {
        if (profileId == null || !profilesById.containsKey(profileId)) return;
        if (optionsFor(navigationProgram).exclusive()) showProgramNavigation(null);
        clearConnectionSearch();
        var nodes = ((DefaultMutableTreeNode) tree.getModel().getRoot()).preorderEnumeration();
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode) nodes.nextElement();
            if (node.getUserObject() instanceof SidebarItem.ConnectionItem item && profileId.equals(item.id())) {
                TreePath path = new TreePath(node.getPath());
                rebuilding = true;
                try {
                    TreePath parent = path.getParentPath();
                    while (parent != null) { tree.expandPath(parent); parent = parent.getParentPath(); }
                    tree.setSelectionPath(path);
                    tree.scrollPathToVisible(path);
                } finally { rebuilding = false; }
                tree.requestFocusInWindow();
                return;
            }
        }
    }

    private static String escapeTip(String value) {
        return Objects.toString(value, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public void updateSystem(ConnectionProfile profile, ConnectionSystem detected) {
        var current = profilesById.get(profile.id());
        if (current == null || !Objects.equals(profile.host(), current.host()) || profile.port() != current.port()
                || current.connectionType() != profile.connectionType() || detected == ConnectionSystem.UNKNOWN) return;
        if (systems.put(profile.id(), detected) == detected) return;
        if (!search.getText().isBlank()) rebuildTree();
        else tree.repaint();
        for (var section : List.of(recent, favorites)) {
            for (var component : section.getComponents()) {
                if (component instanceof JButton button && ("welcome.connection." + profile.id()).equals(button.getName())
                        && button.getComponent(0) instanceof JLabel symbol) symbol.setIcon(connectionIcon(profile.id()));
            }
        }
    }

    public void restoreSidebarOrder(String key, String saved) {
        orderKey = key;
        order = new SidebarOrder(saved);
    }

    public void updateConnections(List<FolderProfile> folders, List<ConnectionProfile> profiles, Set<String> collapsed) {
        updateConnections(folders, profiles, collapsed, Map.of());
    }

    public void updateConnections(List<FolderProfile> folders, List<ConnectionProfile> profiles, Set<String> collapsed,
                                  Map<String, ConnectionSystem> detected) {
        profilesById.clear();
        systems.clear();
        for (var profile : profiles) {
            profilesById.put(profile.id(), profile);
            var os = detected.get(profile.id());
            systems.put(profile.id(), os == null || profile.connectionType() != ConnectionType.SSH
                    ? ConnectionSystem.guess(profile) : os);
        }
        folderHierarchy = FolderHierarchy.from(folders);
        this.folders = folderHierarchy.folders(); this.profiles = List.copyOf(profiles);
        this.profileUpdatedAt = profiles.stream().collect(java.util.stream.Collectors.toMap(ConnectionProfile::id,
                profile -> profile.updatedAt() == null ? java.time.Instant.EPOCH : profile.updatedAt(), (left, right) -> left));
        this.collapsed.clear(); this.collapsed.addAll(collapsed);
        rebuildTree();
    }

    private void rebuildTree() {
        searchDelay.stop();
        hoveredConnectionPath = null;
        Set<String> selection = new HashSet<>();
        selectedItems().forEach(item -> selection.add(item.id()));
        rebuilding = true;
        try {
            var root = new DefaultMutableTreeNode();
            Map<String, DefaultMutableTreeNode> directory = new HashMap<>();
            for (var folder : folders) directory.put(folder.id(), new DefaultMutableTreeNode(
                    new SidebarItem.FolderItem(folder.id(), folder.name(), folder.parentId())));
            for (var folder : folders) directory.getOrDefault(folder.parentId(), root).add(directory.get(folder.id()));
            for (var profile : profiles) directory.getOrDefault(profile.folderId(), root).add(new DefaultMutableTreeNode(
                    new SidebarItem.ConnectionItem(profile.id(), profile.displayName(), profile.connectionType(), profile.summary())));
            sortTree(root);
            String query = search.getText().strip().toLowerCase(Locale.ROOT);
            if (!query.isBlank()) filter(root, query);
            tree.setModel(new DefaultTreeModel(root));
            List<TreePath> selected = new ArrayList<>();
            var nodes = root.preorderEnumeration();
            while (nodes.hasMoreElements()) {
                var node = (DefaultMutableTreeNode) nodes.nextElement();
                TreePath path = new TreePath(node.getPath());
                if (node.getUserObject() instanceof SidebarItem item) {
                    if (item instanceof SidebarItem.FolderItem && (!query.isBlank() || !collapsed.contains(item.id()))) tree.expandPath(path);
                    if (selection.contains(item.id())) selected.add(path);
                }
            }
            tree.setSelectionPaths(selected.toArray(TreePath[]::new));
        } finally { rebuilding = false; }
    }

    private void sortTree(DefaultMutableTreeNode parent) {
        var children = new ArrayList<DefaultMutableTreeNode>();
        for (int i = 0; i < parent.getChildCount(); i++) children.add((DefaultMutableTreeNode) parent.getChildAt(i));
        children.sort((left, right) -> compareTreeItems(left.getUserObject(), right.getUserObject()));
        parent.removeAllChildren();
        children.forEach(parent::add);
        children.stream().filter(node -> node.getUserObject() instanceof SidebarItem.FolderItem).forEach(this::sortTree);
    }

    private int compareTreeItems(Object left, Object right) {
        boolean leftFolder = left instanceof SidebarItem.FolderItem;
        boolean rightFolder = right instanceof SidebarItem.FolderItem;
        if (leftFolder != rightFolder && foldersAlwaysOnTop) return leftFolder ? -1 : 1;
        if ("custom".equals(sidebarSort)) {
            int byRank = Integer.compare(order.rank((SidebarItem) left), order.rank((SidebarItem) right));
            if (byRank != 0) return byRank;
        }
        if ("type".equals(sidebarSort) && !leftFolder && !rightFolder) {
            var leftItem = (SidebarItem.ConnectionItem) left;
            var rightItem = (SidebarItem.ConnectionItem) right;
            String leftType = leftItem.connectionType() == null ? "" : leftItem.connectionType().name();
            String rightType = rightItem.connectionType() == null ? "" : rightItem.connectionType().name();
            int byType = leftType.compareToIgnoreCase(rightType);
            if (byType != 0) return byType;
        }
        if (sidebarSort.startsWith("modified-") && !leftFolder && !rightFolder) {
            var leftId = ((SidebarItem.ConnectionItem) left).id();
            var rightId = ((SidebarItem.ConnectionItem) right).id();
            var leftUpdated = profileUpdatedAt.getOrDefault(leftId, java.time.Instant.EPOCH);
            var rightUpdated = profileUpdatedAt.getOrDefault(rightId, java.time.Instant.EPOCH);
            int byTime = leftUpdated.compareTo(rightUpdated);
            if (byTime != 0) return "modified-newest".equals(sidebarSort) ? -byTime : byTime;
        }
        String leftName = left instanceof SidebarItem item ? item.displayName() : "";
        String rightName = right instanceof SidebarItem item ? item.displayName() : "";
        return leftName.compareToIgnoreCase(rightName);
    }

    private boolean matchesConnection(SidebarItem.ConnectionItem item, String query) {
        var profile = profilesById.get(item.id());
        if (profile == null) return false;
        String tagQuery = query.startsWith("#") ? query.substring(1) : query;
        return item.summary().toLowerCase(Locale.ROOT).contains(query)
                || systems.get(item.id()).label().toLowerCase(Locale.ROOT).contains(query)
                || profile.tags().stream().anyMatch(tag -> tag.toLowerCase(Locale.ROOT).contains(tagQuery));
    }

    private boolean filter(DefaultMutableTreeNode node, String query) {
        Object value = node.getUserObject();
        if (value instanceof SidebarItem item && (item.displayName().toLowerCase(Locale.ROOT).contains(query)
                || item instanceof SidebarItem.ConnectionItem connection && matchesConnection(connection, query))) return true;
        for (int i = node.getChildCount() - 1; i >= 0; i--) {
            if (!filter((DefaultMutableTreeNode) node.getChildAt(i), query)) node.remove(i);
        }
        return node.getChildCount() > 0;
    }

    public void updateProjects(List<ProjectProfile> choices, String activeId) {
        var all = new ArrayList<ProjectProfile>();
        all.add(new ProjectProfile(null, text("project.label.default"), text("project.popup.defaultDescription")));
        all.addAll(choices);
        projectChoices = List.copyOf(all);
        activeProject = projectChoices.stream().filter(project -> Objects.equals(project.id(), activeId))
                .findFirst().orElse(projectChoices.getFirst());
        projects.setText(activeProject.name());
        projects.setIcon(new ProjectAvatar(activeProject.name(), activeProject.id(), 20));
        if (SystemInfo.isWindows) updateHeaderMenuVisibility();
    }

    private void showProjectPopup() {
        var rows = new ArrayList<IdeaListPopup.Row>();
        var manage = IdeaListPopup.Row.action(text("project.menu.manage"),
                new WorkbenchIcon(WorkbenchIcon.Kind.PROJECT), "", null, actions.projects());
        boolean others = false;
        for (var project : projectChoices) {
            if (Objects.equals(project, activeProject)) rows.add(projectRow(project, text("project.popup.current")));
        }
        for (var project : projectChoices) {
            if (Objects.equals(project, activeProject)) continue;
            rows.add(projectRow(project, others ? null : text("project.popup.other")));
            others = true;
        }
        var popup = new IdeaListPopup(rows, text("project.search.prompt"), text("switcher.empty"), manage);
        popup.show(projects, 0, projects.getHeight() + 4);
    }

    private IdeaListPopup.Row projectRow(ProjectProfile project, String group) {
        String detail = project.name().equals(project.description()) ? null : project.description();
        return new IdeaListPopup.Row(project.name(), detail,
                new ProjectAvatar(project.name(), project.id(), 28), Objects.equals(project, activeProject) ? "✓" : "", group,
                true, List.of(), () -> actions.project().accept(project));
    }

    public void addTab(Object id, String title, JComponent view, Runnable close) {
        addTab(id, title, view, close, "");
    }

    public void addTab(Object id, String title, JComponent view, Runnable close, String connectionSummary) {
        insertTab(tabs, tabs.getTabCount(), id, title, view, close, connectionSummary);
    }

    /** Replace a resumed offline page in its own split without first pruning the group. */
    public boolean replaceTab(Object previousId, Object id, String title, JComponent view,
                              Runnable close, String connectionSummary) {
        var previous = tabHosts.get(previousId);
        var group = groupFor(previous);
        if (group == null || tabHosts.containsKey(id)) return false;
        boolean selected = group.getSelectedComponent() == previous;
        selectingTab = true;
        try {
            insertTab(group, group.indexOfComponent(previous), id, title, view, close, connectionSummary);
            if (selected) group.setSelectedComponent(tabHosts.get(id));
        } finally { selectingTab = false; }
        removeTab(previousId);
        return true;
    }

    private void insertTab(JTabbedPane destination, int position, Object id, String title, JComponent view,
                           Runnable close, String connectionSummary) {
        tabConnectionSummaries.put(id, connectionSummary == null ? "" : connectionSummary);
        var host = IslandPanel.workbench(new BorderLayout(), "canvas", "panel");
        host.setPluginContent(id instanceof ProgramTab);
        host.setOpaque(false);
        host.add(view);
        tabViews.put(id, view); tabHosts.put(id, host); viewTabs.put(host, id);
        tabCloseActions.put(id, close);
        if (view instanceof SwingSessionView session) {
            session.setToolPagesChanged(() -> {
                if (tabViews.get(viewTabs.get(tabs.getSelectedComponent())) == session) syncToolWindow();
            });
            session.setToolPageAction(index -> {
                if (!Objects.equals(viewTabs.get(tabs.getSelectedComponent()), id)) return;
                String key = session.toolKey(index);
                if (key != null) showDockedTool(key);
                syncToolWindow();
            });
        }
        Icon icon = id instanceof ProgramTab page ? page.icon : null;
        destination.insertTab(title, icon, host, id instanceof ProgramTab page ? page.tooltip : null, position);
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        header.setOpaque(false);
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(title);
        label.setIcon(icon != null ? icon : new WorkbenchIcon(WorkbenchIcon.Kind.TERMINAL));
        if (id instanceof ProgramTab page) label.setToolTipText(page.tooltip);
        header.add(label);
        tabDrags.get(destination).install(header);
        tabDrags.get(destination).install(label);
        MouseAdapter context = new MouseAdapter() {
            private boolean popupShown;
            public void mousePressed(MouseEvent event) {
                popupShown = false;
                if (isPopupRequest(event)) { popup(event); popupShown = true; }
            }
            public void mouseReleased(MouseEvent event) {
                if (!popupShown && isPopupRequest(event)) popup(event);
                popupShown = false;
            }
            private void popup(MouseEvent event) {
                JTabbedPane group = groupFor(host);
                if (group != null) showTabContext(id, group, SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), group));
            }
        };
        header.addMouseListener(context);
        label.addMouseListener(context);
        TabCloseButton closeButton = new TabCloseButton(modifiers -> {
            if ((modifiers & (java.awt.event.ActionEvent.ALT_MASK | java.awt.event.InputEvent.ALT_DOWN_MASK)) != 0) {
                JTabbedPane owner = groupFor(host);
                if (owner != null) {
                    List<Object> otherTabs = new ArrayList<>();
                    for (int i = 0; i < owner.getTabCount(); i++) {
                        Object other = viewTabs.get(owner.getComponentAt(i));
                        if (other != null && !Objects.equals(other, id)) otherTabs.add(other);
                    }
                    otherTabs.forEach(this::closeExistingTab);
                }
            } else {
                close.run();
            }
        });
        String closeShortcut = com.formdev.flatlaf.util.SystemInfo.isMacOS ? "⌘W" : "Ctrl+F4";
        String closeModifier = com.formdev.flatlaf.util.SystemInfo.isMacOS ? "Option" : "Alt";
        closeButton.setToolTipText(text("tab.close.tooltip").replace("{shortcut}", closeShortcut)
                .replace("{modifier}", closeModifier));
        closeButton.getAccessibleContext().setAccessibleName(text("tab.close"));
        header.add(closeButton);
        closeButton.addMouseListener(context);
        destination.setTabComponentAt(destination.indexOfComponent(host), header);
        syncToolWindow();
        updateSessionSelector();
        if (activeProgram == null) showWorkspace("tabs");
    }

    private static boolean isPopupRequest(MouseEvent event) {
        return event.isPopupTrigger() || SwingUtilities.isRightMouseButton(event)
                || (event.getModifiersEx() & MouseEvent.BUTTON3_DOWN_MASK) != 0;
    }

    public void removeTab(Object id) {
        if (Objects.equals(id, focusedTab)) setTerminalFocusMode(false);
        Component view = tabViews.remove(id);
        tabConnectionSummaries.remove(id);
        if (view == null) return;
        if (view == toolWindowOwner) releaseToolWindow();
        JPanel host = tabHosts.remove(id);
        JTabbedPane owner = groupFor(host);
        tabCloseActions.remove(id);
        viewTabs.remove(host);
        selectingTab = true;
        try { if (owner != null) owner.remove(host); } finally { selectingTab = false; }
        if (owner != null) pruneEmptyGroup(owner);
        if (!workspaceSplits.groups().contains(tabs)) tabs = workspaceSplits.groups().getFirst();
        activateGroup(tabs, true);
        syncToolWindow();
        if (id instanceof ProgramTab page) {
            // Plugin pages own their resources. In particular, removing a welcome tab must not deactivate its plugin.
            PluginGlass.detach(page.content);
            host.remove(page.content);
        } else if (view instanceof AutoCloseable closeable) {
            try { closeable.close(); } catch (Exception error) { throw new IllegalStateException(error); }
        }
        updateSessionSelector();
        if (tabViews.isEmpty() && activeProgram == null) showWorkspace("welcome");
    }

    public void ensureFiles(Object id) {
        if(!(tabViews.get(id) instanceof SwingSessionView session)) throw new IllegalStateException("Session surface is not ready");
        session.ensureFiles();
    }
    public void selectTab(Object id) {
        selectTab(id, true);
    }

    public void selectTab(Object id, boolean reveal) {
        Component host = tabHosts.get(id);
        JTabbedPane owner = groupFor(host);
        if (owner == null) return;
        if (reveal) pendingLayout = null;
        tabs = owner;
        selectingTab = true;
        try { owner.setSelectedComponent(host); } finally { selectingTab = false; }
        if (reveal && activeProgram != null) hideProgramWorkspace();
        else syncToolWindow();
        updateSessionSelector();
    }

    /** Ordered by split and tab position, not by the order that connections finished opening. */
    public Map<Object, JComponent> workspaceViews() {
        Map<Object, JComponent> result = new LinkedHashMap<>();
        for (var host : orderedHosts()) {
            Object id = viewTabs.get(host);
            if (id != null) result.put(id, tabViews.get(id));
        }
        return Collections.unmodifiableMap(result);
    }

    public void setWorkspaceRestored(Consumer<List<Object>> listener) {
        workspaceRestored = Objects.requireNonNull(listener);
    }

    public boolean workspaceRestoring() {
        return resumeQueued || programPages.values().stream().anyMatch(page ->
                Boolean.FALSE.equals(page.content().getClientProperty("jlshell.workspace.restored")));
    }

    /** Ask each mounted program to snapshot on the EDT. Await its storage completion off the EDT. */
    public CompletableFuture<Void> flushProgramWorkspaces() {
        var writes = new ArrayList<CompletableFuture<?>>();
        for (var page : List.copyOf(programPages.values())) {
            try {
                var content = page.content();
                if (content.getClientProperty("jlshell.workspace.flushAsync") instanceof Supplier<?> async
                        && async.get() instanceof CompletableFuture<?> write) writes.add(write);
                else if (content.getClientProperty("jlshell.workspace.flush") instanceof Runnable action) action.run();
            } catch (RuntimeException | LinkageError failure) {
                writes.add(CompletableFuture.failedFuture(failure));
            }
        }
        return CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new));
    }

    public WorkspaceLayout captureWorkspace(Function<Object, String> key) {
        var tree = workspaceSplits.capture(component -> key.apply(viewTabs.get(component)));
        Object selected = viewTabs.get(tabs.getSelectedComponent());
        return new WorkspaceLayout(tree, selected == null ? null : key.apply(selected),
                navigationProgram, activeProgram);
    }

    /** Plugins may finish loading after the terminal pages. Coalesce their opens into one layout pass. */
    private void resumeLayout() {
        if (pendingLayout == null || resumeQueued) return;
        resumeQueued = true;
        SwingUtilities.invokeLater(() -> {
            resumeQueued = false;
            var pending = pendingLayout;
            if (pending != null) applyWorkspace(pending.layout(), pending.key());
        });
    }

    public void applyWorkspace(WorkspaceLayout layout, Function<Object, String> key) {
        pendingLayout = null;
        if (layout == null) return;
        var ids = new HashMap<String, Object>();
        for (Object id : tabViews.keySet()) {
            String name = key.apply(id);
            if (name != null && !name.isBlank()) ids.putIfAbsent(name, id);
        }
        var tree = layout.available(ids.keySet());
        if (tree != null) {
            restoreGroups(tree, ids);
            Object active = ids.get(layout.active());
            if (active == null) active = viewTabs.get(tabs.getSelectedComponent());
            if (active != null) {
                selectTab(active, false);
                actions.selectTab().accept(active);
            }
            workspaceRestored.accept(List.copyOf(workspaceViews().keySet()));
        }
        var active = programPages.get(layout.activeProgram());
        if (active != null && active.tabs() == null) revealProgramWorkspace(layout.activeProgram());
        else if (activeProgram != null) hideProgramWorkspace();
        var navigation = programPages.get(layout.navigationProgram());
        if (navigation != null && navigation.navigation() != null) showProgramNavigation(layout.navigationProgram());
        else if (navigationProgram != null) showProgramNavigation(null);
        if (!ids.keySet().containsAll(layout.keys()) || layout.activeProgram() != null && active == null
                || layout.navigationProgram() != null && navigation == null)
            pendingLayout = new PendingLayout(layout, key);
    }

    private void restoreGroups(WorkspaceLayout.Node tree, Map<String, Object> ids) {
        var start = workspaceSplits.groups().getFirst();
        mergeGroups(start, true);
        tabs = start;
        var selected = new IdentityHashMap<JTabbedPane, Component>();
        var order = new ArrayList<Object>();
        workspaceSplits.arrange(start, tree, (group, leaf) -> {
            for (String key : leaf.tabs()) {
                Object id = ids.get(key);
                order.add(id);
                var host = tabHosts.get(id);
                transferTab(host, start, group);
                if (key.equals(leaf.selected())) selected.put(group, host);
            }
        });
        reorderTabs(order);
        selectingTab = true;
        try { selected.forEach(JTabbedPane::setSelectedComponent); }
        finally { selectingTab = false; }
    }

    private void moveTabLocally(JTabbedPane group, Component host, Integer target) {
        var order = new ArrayList<Object>();
        for (int i = 0; i < group.getTabCount(); i++) order.add(viewTabs.get(group.getComponentAt(i)));
        Object id = viewTabs.get(host);
        if (order.remove(id)) { order.add(Math.min(target, order.size()), id); reorderTabs(order); }
    }

    public void reorderTabs(List<Object> order) {
        selectingTab = true;
        try {
            for (JTabbedPane group : workspaceSplits.groups()) {
                Component selected = group.getSelectedComponent();
                int position = 0;
                for (Object id : order) {
                    Component host = tabHosts.get(id);
                    int index = group.indexOfComponent(host);
                    if (index < 0) continue;
                    if (index != position) {
                        String title = group.getTitleAt(index);
                        Component header = group.getTabComponentAt(index);
                        Icon icon = group.getIconAt(index);
                        String tip = group.getToolTipTextAt(index);
                        group.removeTabAt(index);
                        group.insertTab(title, icon, host, tip, position);
                        group.setTabComponentAt(position, header);
                    }
                    position++;
                }
                if (selected != null) group.setSelectedComponent(selected);
            }
        } finally { selectingTab = false; }
    }

    private void updateSessionSelector() {
        int index = tabs.getSelectedIndex();
        connectionName.setText(index < 0 ? text("workspace.noOpenSessions") : tabs.getTitleAt(index));
        if (viewTabs.get(tabs.getSelectedComponent()) instanceof ProgramTab page) page.activated();
        connectionName.setIcon(index < 0 ? null : tabIcon(tabs, index));
        updateProgramStripe();
        connectionName.setEnabled(!tabViews.isEmpty());
        terminalFocusButton.setVisible(canFocusTerminal());
        if (isTerminalFocusMode()) setTerminalFocusMode(canFocusTerminal());
        updateHeaderMenuVisibility();
        if (status != null) status.refresh();
    }

    public boolean canFocusTerminal() {
        return activeProgram == null && viewTabs.containsKey(tabs.getSelectedComponent());
    }

    public boolean isTerminalFocusMode() {
        return focusedTab != null;
    }

    public void setTerminalFocusShortcut(String shortcut) {
        focusShortcut = shortcut;
        updateFocusHint();
    }

    private void updateFocusHint() {
        String label = text(isTerminalFocusMode() ? "focusMode.exit" : "focusMode.enter");
        terminalFocusButton.getAccessibleContext().setAccessibleName(label);
        terminalFocusButton.setToolTipText(focusShortcut.isBlank() ? label : label + "  " + focusShortcut);
    }

    /** Keep the original tab hosts, sidebar and split panes mounted at their normal sizes. */
    public void setTerminalFocusMode(boolean enabled) {
        enabled = enabled && canFocusTerminal();
        Object next = enabled ? viewTabs.get(tabs.getSelectedComponent()) : null;
        if (Objects.equals(next, focusedTab)) return;
        boolean changeChrome = enabled != isTerminalFocusMode();
        // Same-window lightweight reparenting avoids disposing and recreating the terminal peer.
        if (focusedTab != null) tabHosts.get(focusedTab).setComponentZOrder(tabViews.get(focusedTab), 0);
        focusedTab = next;
        if (next != null) focusedTerminal.setComponentZOrder(tabViews.get(next), 0);
        if (changeChrome) {
            ((CardLayout) workbenchCards.getLayout()).show(workbenchCards, enabled ? "terminal" : "workbench");
            projects.setVisible(!enabled);
            settingsButton.setVisible(!enabled);
            focusedTitle.setVisible(enabled);
            (enabled ? focusedTitle : headerActions).setComponentZOrder(connectionName, 0);
            updateGlassControls();
            terminalFocusButton.setIcon(new WorkbenchIcon(enabled
                    ? WorkbenchIcon.Kind.EXIT_FOCUS : WorkbenchIcon.Kind.ENTER_FOCUS));
            updateFocusHint();
            updateHeaderMenuVisibility();
        }
        root.revalidate();
        root.repaint();
        Component view = tabViews.get(viewTabs.get(tabs.getSelectedComponent()));
        SwingUtilities.invokeLater(() -> {
            if (view == null || !view.isShowing() || view != tabViews.get(viewTabs.get(tabs.getSelectedComponent()))) return;
            if (view instanceof SwingSessionView session) session.requestTerminalFocus();
            else if (view instanceof com.jlshell.terminal.support.JlshellJediTermWidget widget)
                widget.getTerminalPanel().requestFocusInWindow();
            else view.requestFocusInWindow();
        });
    }

    private static Icon tabIcon(JTabbedPane group, int index) {
        return group.getIconAt(index) != null ? group.getIconAt(index) : new WorkbenchIcon(WorkbenchIcon.Kind.TERMINAL);
    }

    private void showSessionPopup() {
        var rows = new ArrayList<IdeaListPopup.Row>();
        Component selected = tabs.getSelectedComponent();
        for (JTabbedPane group : workspaceSplits.groups()) for (int i = 0; i < group.getTabCount(); i++) {
            Component host = group.getComponentAt(i);
            Object id = viewTabs.get(host);
            rows.add(new IdeaListPopup.Row(group.getTitleAt(i), tabConnectionSummaries.getOrDefault(id, ""),
                    tabIcon(group, i), host == selected ? "✓" : "", null, true,
                    List.of(), () -> {
                if (tabHosts.get(id) != host) return;
                selectTab(id);
                actions.selectTab().accept(id);
            }));
        }
        showConnectionSwitcher(rows, connectionName, text("workspace.openSessions"));
    }

    private void showToolConnectionPopup() {
        if (!(rightToolWindowOwner instanceof SwingSessionView source)) return;
        source.selectToolPage(source.toolIndex(rightKey));
        var page = source.selectedToolPage();
        var rows = new ArrayList<IdeaListPopup.Row>();
        for (JTabbedPane group : workspaceSplits.groups()) for (int i = 0; i < group.getTabCount(); i++) {
            Object id = viewTabs.get(group.getComponentAt(i));
            if (!(tabViews.get(id) instanceof SwingSessionView session) || session.findToolPage(page) < 0) continue;
            rows.add(new IdeaListPopup.Row(group.getTitleAt(i),
                    tabConnectionSummaries.getOrDefault(id, ""), new WorkbenchIcon(WorkbenchIcon.Kind.TERMINAL),
                    session == source ? "✓" : "", null, true, List.of(), () -> {
                // 弹窗显示期间插件页/会话可能被关闭，点击时重新核对快照。
                if (tabViews.get(id) != session || rightToolWindowOwner != source
                        || !Objects.equals(page, source.selectedToolPage())) return;
                int index = session.findToolPage(page);
                if (index < 0) return;
                session.selectToolPage(index);
                rightToolWindowVisible = true;
                rightKey = session.toolKey(index);
                selectTab(id);
                actions.selectTab().accept(id);
            }));
        }
        showConnectionSwitcher(rows, toolConnection, text("workspace.toolConnections"));
    }

    private void showConnectionSwitcher(List<IdeaListPopup.Row> rows, JButton anchor, String prompt) {
        var popup = new IdeaListPopup(numberDuplicateSessions(rows), prompt, text("switcher.empty"), null);
        // 聚焦模式的会话入口位于左上角，普通模式靠右，按按钮在窗口内的位置决定对齐方向。
        int x = SwingUtilities.convertPoint(anchor, 0, 0, frame).x;
        int offset = Math.min(0, frame.getWidth() - x - popup.getPreferredSize().width - 8);
        popup.show(anchor, Math.max(-x, offset), anchor.getHeight() + 4);
    }

    static List<IdeaListPopup.Row> numberDuplicateSessions(List<IdeaListPopup.Row> rows) {
        // 同一连接可开多个终端。按标签页顺序编号，搜索后也保持原来的编号和会话标识。
        record SessionLabel(String title, String detail) {}
        var counts = new HashMap<SessionLabel, Integer>();
        for (var row : rows) counts.merge(new SessionLabel(row.title(), row.detail()), 1, Integer::sum);
        var indices = new HashMap<SessionLabel, Integer>();
        return rows.stream().map(row -> {
            var label = new SessionLabel(row.title(), row.detail());
            if (counts.get(label) == 1) return row;
            String title = row.title() + "  #" + indices.merge(label, 1, Integer::sum);
            return new IdeaListPopup.Row(title, row.detail(), row.icon(), row.shortcut(), row.group(),
                    row.enabled(), row.children(), row.action());
        }).toList();
    }

    private void rebindHeader(Component header, JTabbedPane source, JTabbedPane destination) {
        if (header == null) return;
        var old = tabDrags.get(source);
        var next = tabDrags.get(destination);
        old.uninstall(header); next.install(header);
        if (header instanceof Container parent) for (Component child : parent.getComponents()) {
            if (child instanceof JLabel) { old.uninstall(child); next.install(child); }
        }
    }

    private void transferTab(Component host, JTabbedPane source, JTabbedPane target) {
        int index = source.indexOfComponent(host);
        if (index < 0 || source == target) return;
        String title = source.getTitleAt(index);
        Component header = source.getTabComponentAt(index);
        Icon icon = source.getIconAt(index);
        String tip = source.getToolTipTextAt(index);
        selectingTab = true;
        try {
            source.removeTabAt(index);
            target.addTab(title, icon, host, tip);
            target.setTabComponentAt(target.indexOfComponent(host), header);
            rebindHeader(header, source, target);
            target.setSelectedComponent(host);
        } finally { selectingTab = false; }
    }

    private void pruneEmptyGroup(JTabbedPane group) {
        if (group.getTabCount() == 0 && workspaceSplits.inSplit(group)) {
            workspaceSplits.removeEmpty(group);
            var drag = tabDrags.remove(group);
            if (drag != null) drag.close();
        }
    }

    private void closeEmptyGroup(JTabbedPane group) {
        if (group.getTabCount() != 0 || !workspaceSplits.inSplit(group)) return;
        boolean active = tabs == group;
        JTabbedPane next = workspaceSplits.siblings(group).stream()
                .filter(candidate -> candidate.getSelectedComponent() != null).findFirst()
                .orElseGet(() -> workspaceSplits.groups().stream()
                        .filter(candidate -> candidate != group && candidate.getSelectedComponent() != null)
                        .findFirst().orElseGet(() -> workspaceSplits.siblings(group).getFirst()));
        pruneEmptyGroup(group);
        if (active || !workspaceSplits.groups().contains(tabs)) activateGroup(next, true);
    }

    void splitTab(Object id, int orientation) {
        Component host = tabHosts.get(id);
        JTabbedPane source = groupFor(host);
        if (source == null) return;
        JTabbedPane destination = workspaceSplits.split(source, orientation);
        transferTab(host, source, destination);
        // 保留空来源组，可把另一已有会话拖入，不创建/复制 SSH 连接。
        activateGroup(destination, true);
        host.requestFocusInWindow();
    }

    void moveTabToOppositeGroup(Object id) {
        Component host = tabHosts.get(id);
        JTabbedPane source = groupFor(host);
        if (source == null) return;
        List<JTabbedPane> others = workspaceSplits.siblings(source);
        if (others.isEmpty()) return;
        JTabbedPane target = others.getFirst();
        transferTab(host, source, target);
        activateGroup(target, true);
        pruneEmptyGroup(source);
    }

    void unsplitTab(Object id, boolean all) {
        Component host = tabHosts.get(id);
        JTabbedPane target = groupFor(host);
        if (target == null) return;
        mergeGroups(target, all);
        selectTab(id);
        actions.selectTab().accept(id);
    }

    private void mergeGroups(JTabbedPane target, boolean all) {
        for (JTabbedPane removed : workspaceSplits.unsplit(target, all, (source, destination) -> {
            while (source.getTabCount() > 0) transferTab(source.getComponentAt(0), source, destination);
        })) {
            var drag = tabDrags.remove(removed);
            if (drag != null) drag.close();
        }
    }

    private void showTabContext(Object id, JTabbedPane group, Point point) {
        actions.tabContext().accept(id, specs -> SwingUtilities.invokeLater(() -> {
            if (!frame.isShowing() || !group.isShowing() || !tabHosts.containsKey(id) || groupFor(tabHosts.get(id)) != group) return;
            var rows = tabContextRows(id, specs);
            var popup = new com.jlshell.ui.swing.idea.IdeaListPopup(rows, 220, false, "",
                    com.jlshell.ui.swing.idea.IdeaListPopup.Style.CONTEXT);
            KeyStroke closeKey = KeyStroke.getKeyStroke(com.formdev.flatlaf.util.SystemInfo.isMacOS ? "meta W" : "ctrl F4");
            if (!shortcuts.containsKey(closeKey)) popup.bindShortcut(closeKey, rows.getFirst().action());
            popup.show(group, point.x, point.y);
        }));
    }

    List<com.jlshell.ui.swing.idea.IdeaListPopup.Row> tabContextRows(Object id, List<SwingMenuBridge.Item> specs) {
        Component host = tabHosts.get(id);
        JTabbedPane group = groupFor(host);
        if (group == null) return List.of();
        int current = group.indexOfComponent(host);
        var ids = new ArrayList<Object>();
        for (int i = 0; i < group.getTabCount(); i++) ids.add(viewTabs.get(group.getComponentAt(i)));
        var rows = new ArrayList<com.jlshell.ui.swing.idea.IdeaListPopup.Row>();
        KeyStroke closeKey = KeyStroke.getKeyStroke(com.formdev.flatlaf.util.SystemInfo.isMacOS ? "meta W" : "ctrl F4");
        rows.add(tabMenuRow("tab.close", null, "", true, () -> tabCloseActions.getOrDefault(id, () -> {}).run(),
                shortcuts.containsKey(closeKey) ? "" : com.formdev.flatlaf.util.SystemInfo.isMacOS ? "⌘W" : "Ctrl+F4"));
        rows.add(tabMenuRow("tab.closeOthersInGroup", null, null, ids.size() > 1,
                () -> ids.stream().filter(other -> !Objects.equals(other, id)).forEach(this::closeExistingTab), ""));
        rows.add(tabMenuRow("tab.closeAllInGroup", null, null, !ids.isEmpty(), () -> ids.forEach(this::closeExistingTab), ""));
        rows.add(tabMenuRow("tab.closeLeft", null, null, current > 0,
                () -> ids.subList(0, current).forEach(this::closeExistingTab), ""));
        rows.add(tabMenuRow("tab.closeRight", null, null, current < ids.size() - 1,
                () -> ids.subList(current + 1, ids.size()).forEach(this::closeExistingTab), ""));
        rows.add(tabMenuRow("tab.splitRight", WorkbenchIcon.Kind.SPLIT_RIGHT, "", true,
                () -> splitTab(id, JSplitPane.HORIZONTAL_SPLIT), ""));
        rows.add(tabMenuRow("tab.splitDown", WorkbenchIcon.Kind.SPLIT_DOWN, null, true,
                () -> splitTab(id, JSplitPane.VERTICAL_SPLIT), ""));
        boolean split = workspaceSplits.inSplit(group);
        rows.add(tabMenuRow("tab.moveToGroup", null, null, split, () -> moveTabToOppositeGroup(id), ""));
        rows.add(tabMenuRow("tab.changeSplitOrientation", null, null, split,
                () -> workspaceSplits.changeOrientation(group), ""));
        rows.add(tabMenuRow("tab.unsplit", null, null, split, () -> unsplitTab(id, false), ""));
        if (workspaceSplits.groups().size() > 2) rows.add(tabMenuRow("tab.unsplitAll", null, null, true,
                () -> unsplitTab(id, true), ""));
        specs.stream().filter(item -> Objects.equals(item.text(), text("tab.duplicateSession"))).findFirst().ifPresent(item ->
                rows.add(tabMenuRow("tab.duplicateSession", WorkbenchIcon.Kind.TERMINAL, "", !item.disabled(), item.action(), item.shortcut())));
        return rows;
    }

    private void closeExistingTab(Object id) { tabCloseActions.getOrDefault(id, () -> {}).run(); }

    private com.jlshell.ui.swing.idea.IdeaListPopup.Row tabMenuRow(String key, WorkbenchIcon.Kind icon, String group,
                                                                 boolean enabled, Runnable action, String shortcut) {
        return new com.jlshell.ui.swing.idea.IdeaListPopup.Row(text(key), null,
                icon == null ? null : new WorkbenchIcon(icon), shortcut, group, enabled, List.of(), action);
    }

    public void setSidebarVisible(boolean visible) {
        if (visible && compactRightDock()) hideDock(ToolDockState.Anchor.RIGHT);
        connectionsVisible = visible;
        projectStripe.setSelected(visible);
        layoutSidebar();
    }

    private void setSidebarContainerVisible(boolean visible) {
        if (sidebarVisible == visible) return;
        sidebarVisible = visible;
        JSplitPane activeSplit = rightToolMaximized ? maximizedSplit : split;
        if (!visible) {
            if (!SystemInfo.isWindows && activeSplit.getDividerLocation() > 0) sidebarWidth = activeSplit.getDividerLocation();
            sidebar.setMinimumSize(new Dimension(0, 0));
        }
        else sidebar.setMinimumSize(new Dimension(SystemInfo.isWindows ? WINDOWS_SIDEBAR_MIN : 240, 0));
        sidebar.setVisible(visible);
        activeSplit.setDividerSize(visible ? 4 : 0);
        activeSplit.setDividerLocation(visible ? sidebarWidth : 0);
    }

    // mainSplit 已扣除两侧入口栏。优先保留工作区和右侧已打开的工具，
    // 宽度不足时临时收起左栏，不改变连接列表开关或用户拖动保存的宽度。
    static int windowsSidebarWidth(int width, int preferred, boolean rightOpen) {
        int available = width - WINDOWS_WORKSPACE_MIN - 4 - (rightOpen ? RIGHT_DOCK_RESERVE : 0);
        if (rightOpen && available < WINDOWS_SIDEBAR_MIN) return 0;
        return Math.max(WINDOWS_SIDEBAR_MIN, Math.min(available, preferred));
    }

    private boolean compactRightDock() {
        return SystemInfo.isWindows && mainSplit.getRightComponent() == rightDockContainer
                && mainSplit.getWidth() > 0 && windowsSidebarWidth(mainSplit.getWidth(), sidebarWidth, true) == 0;
    }

    private void fitWindowsSidebar() {
        if (!SystemInfo.isWindows || mainSplit.getWidth() <= 0) return;
        boolean previous = layingOutTools;
        layingOutTools = true;
        try {
            int width = windowsSidebarWidth(mainSplit.getWidth(), sidebarWidth, mainSplit.getRightComponent() != null);
            boolean show = width > 0 && (sidebarSections.getTopComponent() != null || sidebarSections.getBottomComponent() != null);
            projectStripe.setSelected(show && sidebarSections.getTopComponent() == connectionSection);
            setSidebarContainerVisible(show);
            var active = rightToolMaximized ? maximizedSplit : split;
            if (show && active.getDividerLocation() != width) active.setDividerLocation(width);
        } finally { layingOutTools = previous; }
    }

    public void configureNotifications(boolean enabled, java.util.function.Consumer<Boolean> save) {
        status.configureNotifications(enabled, save);
    }

    public void onNotification(Consumer<RecentApplicationLogs.Entry> handler) {
        status.onNotification(handler);
    }

    public String notificationMessage(RecentApplicationLogs.Entry entry) {
        return status.notificationMessage(entry);
    }

    /** Only navigate existing pages. Opening a notice must never start an SSH connection or activate a plugin. */
    public boolean focusNotification(RecentApplicationLogs.Target target, java.util.function.Function<String, Object> findSession) {
        if (target instanceof RecentApplicationLogs.Connection connection) {
            Object id = connection.sessionId() == null ? null : findSession.apply(connection.sessionId());
            if (id != null && tabViews.containsKey(id)) {
                selectTab(id);
                actions.selectTab().accept(id);
                if (rightToolMaximized) toggleMaximizedTool();
                var view = tabViews.get(id);
                if (view instanceof SwingSessionView session) session.requestTerminalFocus();
                else if (view instanceof com.jlshell.terminal.support.JlshellJediTermWidget widget)
                    widget.getTerminalPanel().requestFocusInWindow();
                else view.requestFocusInWindow();
                return true;
            }
            if (!profilesById.containsKey(connection.profileId())) return false;
            setTerminalFocusMode(false);
            if (!connectionsVisible) actions.toggleSidebar().run();
            focusConnection(connection.profileId());
            return true;
        }
        if (target instanceof RecentApplicationLogs.Plugin plugin) {
            if (plugin.pageId() == null) return false;
            if (plugin.sessionId() == null) {
                var page = programPages.get(plugin.pageId());
                return page != null && PluginNotifications.focusTurn(page.content(), plugin.turn())
                        && revealProgramWorkspace(plugin.pageId());
            }
            return focusTool(findSession.apply(plugin.sessionId()), "plugin:" + plugin.pageId(), plugin.turn());
        }
        if (target instanceof RecentApplicationLogs.Transfer transfer)
            return focusTool(findSession.apply(transfer.sessionId()), "files", null);
        return false;
    }

    private boolean focusTool(Object id, String key, UUID turn) {
        if (id == null || !(tabViews.get(id) instanceof SwingSessionView session)) return false;
        int index = session.toolIndex(key);
        if (index < 1 || !session.prepareNotification(index, turn)) return false;
        selectTab(id);
        actions.selectTab().accept(id);
        session.selectToolPage(index);
        showDockedTool(key);
        return true;
    }

    public void setStatus(String message) { status.status(message); }
    public void setTitle(String title) { frame.setTitle(title); }
    public void openPluginPanel() {
        Object id = viewTabs.get(tabs.getSelectedComponent());
        if (!(tabViews.get(id) instanceof SwingSessionView session) || session.toolPageOptions().size() < 2) return;
        session.selectToolPage(2);
        revealSelectedToolPage();
    }
    public void revealSelectedToolPage() {
        Component view = tabViews.get(viewTabs.get(tabs.getSelectedComponent()));
        if (view instanceof SwingSessionView session) showDockedTool(session.toolKey(session.selectedPageIndex()));
    }

    private void showDockedTool(String key) {
        if (key == null) return;
        setTerminalFocusMode(false);
        hideProgramWorkspace();
        ToolDockState.Anchor anchor = toolLayout.anchor(key);
        if (rightToolMaximized && anchor != ToolDockState.Anchor.RIGHT) rightToolMaximized = false;
        switch (anchor) {
            case RIGHT -> { rightKey = key; rightToolWindowVisible = true; }
            case BOTTOM_LEFT -> { bottomLeftKey = key; toolWindowVisible = true; }
            case BOTTOM_RIGHT -> { bottomRightKey = key; bottomRightWindowVisible = true; }
        }
        syncToolWindow(); persistToolLayout();
    }

    public void restoreDefaultLayout() {
        setTerminalFocusMode(false);
        toolLayout.positions.clear(); toolLayout.sidebar = 280; toolLayout.height = 112; toolLayout.width = 380; toolLayout.bottomPercent = 50;
        toolLayout.widths.clear(); toolLayout.heights.clear();
        sidebarWidth = 280; dockHeight = toolLayout.height; rightDockWidth = 380;
        bottomLeftKey = "monitor"; bottomRightKey = null; rightKey = "files";
        rightToolWindowVisible = false; toolWindowVisible = true; bottomRightWindowVisible = false;
        rightToolMaximized = false;
        if (!connectionsVisible) actions.toggleSidebar().run();
        split.setDividerLocation(280);
        syncToolWindow(); persistToolLayout();
    }

    static Dimension restoredWindowSize(String stored, Dimension screen) {
        return restoredWindowSize(stored, screen, SystemInfo.isWindows);
    }

    private static Dimension minimumWindowSize(boolean windows) {
        return windows ? new Dimension(500, 360) : new Dimension(640, 480);
    }

    static Dimension restoredWindowSize(String stored, Dimension screen, boolean windows) {
        var minimum = minimumWindowSize(windows);
        int width = Math.min(1480, (int)(screen.width * .9));
        int height = Math.min(920, (int)(screen.height * .9));
        if (stored != null && stored.matches("[0-9]{1,5}x[0-9]{1,5}")) {
            String[] values = stored.split("x");
            int savedWidth = Integer.parseInt(values[0]), savedHeight = Integer.parseInt(values[1]);
            if (savedWidth >= minimum.width && savedHeight >= minimum.height) {
                width = savedWidth;
                height = savedHeight;
            }
        }
        return new Dimension(Math.max(minimum.width, Math.min(width, screen.width)),
                Math.max(minimum.height, Math.min(height, screen.height)));
    }

    private void persistWindowSize() {
        if (windowSizeReady && (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0
                && !frame.getSize().equals(lastSavedWindowSize)) {
            lastSavedWindowSize = frame.getSize();
            actions.setSetting().accept(WINDOW_SIZE_SETTING, frame.getWidth() + "x" + frame.getHeight());
        }
    }

    private String snapshotToolLayout() {
        toolLayout.leftVisible = toolWindowVisible; toolLayout.bottomRightVisible = bottomRightWindowVisible;
        toolLayout.rightVisible = rightToolWindowVisible;
        toolLayout.leftSelected = bottomLeftKey; toolLayout.bottomRightSelected = bottomRightKey; toolLayout.rightSelected = rightKey;
        return toolLayout.encode();
    }

    private void persistToolLayout() {
        actions.setSetting().accept(ToolDockState.SETTING, snapshotToolLayout());
    }

    /** EDT snapshot for shutdown: stop deferred writes before the settings database closes. */
    public Map<String, String> captureLayoutForShutdown() {
        if (shutdownLayoutSnapshot != null) return shutdownLayoutSnapshot;
        saveLayoutTimer.stop(); saveWindowSizeTimer.stop();
        Map<String, String> result = new LinkedHashMap<>();
        result.put(ToolDockState.SETTING, snapshotToolLayout());
        if (windowSizeReady && (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0
                && !frame.getSize().equals(lastSavedWindowSize)) {
            lastSavedWindowSize = frame.getSize();
            result.put(WINDOW_SIZE_SETTING, frame.getWidth() + "x" + frame.getHeight());
        }
        shutdownLayoutSnapshot = Map.copyOf(result);
        return shutdownLayoutSnapshot;
    }

    public void setMenuBar(JMenuBar menu) {
        appMenuBar = menu;
        mainMenus = Arrays.stream(menu.getComponents()).filter(JMenu.class::isInstance).map(JMenu.class::cast).toList();
        headerMenus.removeAll();
        if (com.formdev.flatlaf.util.SystemInfo.isMacOS) {
            menuButton.setVisible(false);
            MacMenuBridge.install(menu);
        }
        // 对照 IDEA IdeMenuHelper：Windows/Linux 在同一标题区横向展示菜单。
        if (!com.formdev.flatlaf.util.SystemInfo.isMacOS) {
            for (JMenu source : mainMenus) {
                JButton button = new HeaderButton(source.getText());
                button.setName("header.menu." + source.getText());
                button.putClientProperty("JButton.buttonType", "toolBarButton");
                button.setFocusable(false);
                button.setMargin(new Insets(4, 7, 4, 7));
                int mnemonic = source.getText().equals(text("menu.file")) ? 'F'
                        : source.getText().equals(text("menu.connections")) ? 'C'
                        : source.getText().equals(text("menu.account")) ? 'A'
                        : source.getText().equals(text("menu.view")) ? 'V'
                        : source.getText().equals(text("workspace.plugins")) ? 'P'
                        : source.getText().equals(text("menu.settings")) ? 'S'
                        : source.getText().equals(text("menu.help")) ? 'H' : 0;
                if (mnemonic != 0) button.setMnemonic(mnemonic);
                button.addActionListener(event -> requestMenus(specs -> specs.stream()
                        .filter(item -> item.text().equals(source.getText())).findFirst().ifPresent(item ->
                                new com.jlshell.ui.swing.idea.IdeaListPopup(menuRows(item.children()), 220, false, "")
                                        .show(button, 0, button.getHeight() + 4))));
                headerMenus.add(button);
            }
            menuButton.setVisible(false);
        }
        headerMenus.revalidate();
        headerMenus.repaint();
        SwingUtilities.invokeLater(this::updateHeaderMenuVisibility);
    }

    private void updateHeaderMenuVisibility() {
        if (SystemInfo.isWindows && mainToolbar.getWidth() > 0) {
            int fixed = headerActions.getPreferredSize().width;
            if (connectionName.getParent() == headerActions) fixed -= connectionName.getPreferredSize().width;
            if (projects.isVisible()) fixed += menuButton.getPreferredSize().width;
            // 预留边距和标题栏空白拖动区，长名称交给 Swing 截短，切换入口始终可点。
            fitWindowsHeader(projects, connectionName, mainToolbar.getWidth() - fixed - 44);
        }
        if (com.formdev.flatlaf.util.SystemInfo.isMacOS || mainMenus.isEmpty()) {
            menuButton.setVisible(appMenuBar == null && !isTerminalFocusMode());
            return;
        }
        int menuWidth = Arrays.stream(headerMenus.getComponents()).mapToInt(component -> component.getPreferredSize().width).sum();
        Component right = ((BorderLayout) mainToolbar.getLayout()).getLayoutComponent(BorderLayout.EAST);
        boolean fits = mainToolbar.getWidth() >= menuWidth + projects.getPreferredSize().width + right.getPreferredSize().width + 70;
        headerMenus.setVisible(!isTerminalFocusMode() && fits);
        menuButton.setVisible(!isTerminalFocusMode() && !fits);
    }

    static void fitWindowsHeader(JButton project, JButton session, int available) {
        Dimension left = project.getUI().getPreferredSize(project);
        Dimension right = session.getUI().getPreferredSize(session);
        int projectWidth = project.isVisible() ? Math.min(left.width, Math.max(available / 2, available - right.width)) : 0;
        int sessionWidth = Math.max(0, available - projectWidth);
        project.setPreferredSize(projectWidth > 0 && projectWidth < left.width ? new Dimension(projectWidth, left.height) : null);
        session.setPreferredSize(sessionWidth < right.width ? new Dimension(sessionWidth, right.height) : null);
    }
    public void setShortcuts(Map<KeyStroke, Runnable> bindings) { shortcuts.clear(); shortcuts.putAll(bindings); }
    public void setEnabled(boolean enabled) {
        boolean allowed = enabled && !Boolean.TRUE.equals(frame.getRootPane().getClientProperty("jlshell.settingsModal"));
        if (frame.isEnabled() != allowed) frame.setEnabled(allowed);
    }
    public void show() {
        boolean previous = layingOutTools; layingOutTools = true;
        try {
            frame.setVisible(true);
            split.setDividerLocation(sidebarVisible ? sidebarWidth : 0);
            fitWindowsSidebar();
            if (vertical.getBottomComponent() != null) {
                vertical.setDividerLocation(Math.max(150, vertical.getHeight() - dockHeight - 4));
                vertical.doLayout();
                if (vertical.getBottomComponent() == bottomSplit) bottomSplit.setDividerLocation(toolLayout.bottomPercent / 100.0);
            }
        } finally { layingOutTools = previous; }
        SwingUtilities.invokeLater(() -> windowSizeReady = true);
        frame.toFront(); tree.requestFocusInWindow();
    }
    public void hide() { frame.setVisible(false); }
    public JFrame frame() { return frame; }

    public void applyTheme(AppTheme theme, String accent, String family, int fontSize) {
        SwingTheme.install(theme, accent, family, fontSize);
        long revision = SwingTheme.revision();
        if (appliedThemeRevision == revision) return;

        Set<Component> updated = Collections.newSetFromMap(new IdentityHashMap<>());
        Consumer<Component> refresh = component -> SwingTheme.update(component, updated);
        refresh.accept(frame);
        // Hidden docks and tools from inactive sessions may have no parent in the frame.
        refresh.accept(toolDock);
        refresh.accept(bottomRightDock);
        refresh.accept(rightDockContainer);
        for (Component view : tabViews.values()) {
            refresh.accept(view);
            if (view instanceof SwingSessionView session) session.refreshToolTheme(refresh);
        }
        SwingDialogChrome.refreshPreviews();
        root.setBackground(SwingTheme.color("frame"));
        status.applyTheme();
        updateGlassControls();
        mainMenus.forEach(refresh);
        appliedThemeRevision = revision;
        updateTreeRowHeight();
        updateHeaderMenuVisibility();
        frame.revalidate(); frame.repaint();
    }

    private void updateTreeRowHeight() {
        // 按实际字体度量行高，避免系统字体回退或用户放大字体后相邻行文字相互覆盖。
        int line = tree.getFontMetrics(tree.getFont()).getHeight();
        tree.setRowHeight(SystemInfo.isWindows ? Math.max(28, line + 10) : Math.max(24, line + 8));
    }

    private void clearConnectionSearch() {
        if (search.getText().isEmpty() && !searchDelay.isRunning()) return;
        search.setText("");
        rebuildTree();
    }

    public void setMenuProvider(java.util.function.Consumer<java.util.function.Consumer<List<SwingMenuBridge.Item>>> provider) {
        this.menuProvider = provider;
    }

    private void showMainMenu() {
        requestMenus(specs -> new com.jlshell.ui.swing.idea.IdeaListPopup(menuRows(specs, true), 144, false, "")
                .show(menuButton, 0, menuButton.getHeight() + 4));
    }

    private void requestMenus(java.util.function.Consumer<List<SwingMenuBridge.Item>> reply) {
        if (menuProvider != null) menuProvider.accept(items -> SwingUtilities.invokeLater(() -> {
            if (frame.isShowing()) reply.accept(items);
        }));
    }

    private void showSettingsMenu() {
        requestMenus(menus -> {
            var rows = new ArrayList<IdeaListPopup.Row>();
            rows.add(IdeaListPopup.Row.action(text("project.menu.manage"), new WorkbenchIcon(WorkbenchIcon.Kind.PROJECT), "", null, actions.projects()));
            var settings = menus.stream().filter(menu -> text("menu.settings").equals(menu.text()))
                    .findFirst().map(SwingMenuBridge.Item::children).orElse(List.of());
            rows.addAll(menuRows(settings));
            var view = menus.stream().filter(menu -> text("menu.view").equals(menu.text())).findFirst();
            var viewItems = view.map(SwingMenuBridge.Item::children).orElse(List.of());
            rows.add(new IdeaListPopup.Row(text("settings.quick.view"), null, new WorkbenchIcon(WorkbenchIcon.Kind.LAYOUT), "", "", true,
                    menuRows(viewItems.stream().filter(item -> !text("theme.dark").equals(item.text())
                            && !text("theme.light").equals(item.text())).toList()), null));
            for (var menu : menus) for (var item : menu.children()) {
                if (text("menu.help.about").equals(item.text()) || text("menu.help.checkUpdates").equals(item.text())) {
                    var converted = menuRows(List.of(item)).getFirst();
                    var icon = text("menu.help.about").equals(item.text()) ? WorkbenchIcon.Kind.INFO : WorkbenchIcon.Kind.REFRESH;
                    rows.add(new IdeaListPopup.Row(converted.title(), null, new WorkbenchIcon(icon), "", "", converted.enabled(), converted.children(), converted.action()));
                }
            }
            var popup = new IdeaListPopup(rows, 244, false, "", IdeaListPopup.Style.CONTEXT);
            popup.show(settingsButton, settingsButton.getWidth() - popup.getPreferredSize().width, settingsButton.getHeight() + 4);
        });
    }

    private List<com.jlshell.ui.swing.idea.IdeaListPopup.Row> menuRows(List<SwingMenuBridge.Item> specs) {
        return menuRows(specs, false);
    }

    private List<com.jlshell.ui.swing.idea.IdeaListPopup.Row> menuRows(List<SwingMenuBridge.Item> specs, boolean topLevel) {
        var rows = new ArrayList<com.jlshell.ui.swing.idea.IdeaListPopup.Row>();
        String group = null;
        for (var item : specs) {
            if (item.kind() == 1) { group = ""; continue; }
            Icon icon = menuIcon(item.text());
            if (topLevel) {
                WorkbenchIcon.Kind kind = item.text().equals(text("menu.file")) ? WorkbenchIcon.Kind.FOLDER
                        : item.text().equals(text("menu.connections")) ? WorkbenchIcon.Kind.SERVER
                        : item.text().equals(text("menu.account")) ? WorkbenchIcon.Kind.USER
                        : item.text().equals(text("menu.view")) ? WorkbenchIcon.Kind.LAYOUT
                        : item.text().equals(text("workspace.plugins")) ? WorkbenchIcon.Kind.PLUGIN
                        : item.text().equals(text("menu.settings")) ? WorkbenchIcon.Kind.SETTINGS
                        : item.text().equals(text("menu.help")) ? WorkbenchIcon.Kind.HELP : null;
                if (kind != null) icon = new WorkbenchIcon(kind);
            }
            rows.add(new com.jlshell.ui.swing.idea.IdeaListPopup.Row(item.text(), null, icon,
                    item.checked() ? "✓" : item.shortcut(), group, !item.disabled(), menuRows(item.children()), item.action()));
            group = null;
        }
        return rows;
    }

    private static final Map<String, WorkbenchIcon.Kind> MENU_ICONS = Map.of(
            "action.preferences", WorkbenchIcon.Kind.SETTINGS, "action.newConnection", WorkbenchIcon.Kind.ADD,
            "settings.quick.theme", WorkbenchIcon.Kind.THEME, "settings.quick.glass", WorkbenchIcon.Kind.GLASS,
            "settings.quick.terminal", WorkbenchIcon.Kind.TERMINAL, "settings.quick.shortcuts", WorkbenchIcon.Kind.KEYBOARD,
            "settings.quick.account", WorkbenchIcon.Kind.USER, "settings.quick.plugins", WorkbenchIcon.Kind.PLUGIN,
            "settings.quick.import", WorkbenchIcon.Kind.FOLDER, "settings.quick.api", WorkbenchIcon.Kind.SERVER);

    private Icon menuIcon(String title) {
        for (var entry : MENU_ICONS.entrySet())
            if (text(entry.getKey()).equals(title)) return new WorkbenchIcon(entry.getValue());
        return null;
    }

    private void buildToolDock() {
        vertical.setName("workspace.verticalSplit");
        toolDock.setName("monitor.dock");
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 4));
        header.add(bottomHeaderContent(bottomLeftTitle, bottomLeftSummary), BorderLayout.CENTER);
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 1)); tools.setOpaque(false);
        JButton hide = button(WorkbenchIcon.Kind.HIDE, "workspace.hideTools", this::toggleToolWindow);
        hide.setName("workspace.hideBottomLeft"); tools.add(hide);
        addToolCloseButton(tools, ToolDockState.Anchor.BOTTOM_LEFT);
        header.add(tools, BorderLayout.EAST);
        installToolDrag(bottomLeftTitle, () -> bottomLeftKey);
        installToolDrag(header, () -> bottomLeftKey);
        toolDock.add(header, BorderLayout.NORTH);
        dockBody.setOpaque(false);
        dockBody.setBorder(BorderFactory.createEmptyBorder(2, 4, 4, 4));
        toolDock.add(dockBody);
        toolDock.setMinimumSize(new Dimension(0, MIN_MONITOR_DOCK_HEIGHT));
    }

    private JPanel bottomHeaderContent(JLabel title, JPanel summary) {
        JPanel content = new JPanel(new BorderLayout(8, 0));
        content.setOpaque(false);
        summary.setOpaque(false);
        content.add(title, BorderLayout.WEST);
        content.add(summary, BorderLayout.CENTER);
        return content;
    }

    private void addToolCloseButton(JPanel actions, ToolDockState.Anchor anchor) {
        JButton close = button(WorkbenchIcon.Kind.CLOSE, "tab.close", () -> {
            if (tabViews.get(viewTabs.get(tabs.getSelectedComponent())) instanceof SwingSessionView session) {
                session.closeTool(dockSelection(anchor));
            }
        });
        close.setName("workspace.closeTool." + anchor.name());
        close.setVisible(false);
        actions.add(close);
        toolCloseButtons.put(anchor, close);
    }

    private static final class DockTitle extends JLabel {
        DockTitle(String name) {
            setName(name);
            putClientProperty("html.disable", true);
            setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(SwingTheme.color("frame"));
                g.fillRoundRect(0, 2, getWidth(), getHeight() - 4, 8, 8);
            } finally {
                g.dispose();
            }
            super.paintComponent(graphics);
        }
    }

    private void buildRightToolDock() {
        rightDockContainer.setOpaque(false);
        rightDockContainer.setVisible(false);
        rightDockContainer.setPreferredSize(new Dimension(36, 0));

        rightRail.setOpaque(false); rightRail.setName("workspace.rightStripe");
        rightRail.setPreferredSize(new Dimension(36, 0));
        rightToolNavigationHost.setName("workspace.rightTopStripe");
        rightToolNavigationHost.setLayout(new BoxLayout(rightToolNavigationHost, BoxLayout.Y_AXIS));
        rightToolNavigationHost.setOpaque(false);
        rightToolNavigationHost.setBorder(BorderFactory.createEmptyBorder(4, 3, 0, 3));
        rightBottomStripe.setName("workspace.bottomRightStripe");
        rightBottomStripe.setBorder(BorderFactory.createEmptyBorder(0, 3, 0, 3));
        rightRail.add(rightToolNavigationHost, BorderLayout.NORTH);
        rightRail.add(rightBottomStripe, BorderLayout.SOUTH);

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 4));
        JPanel labels = new JPanel();
        labels.setLayout(new BoxLayout(labels, BoxLayout.X_AXIS));
        labels.setOpaque(false);
        labels.add(rightDockTitle);
        labels.add(Box.createHorizontalStrut(10));
        toolConnection.setName("workspace.toolConnection");
        toolConnection.putClientProperty("html.disable", true);
        toolConnection.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 24));
        toolConnection.setHorizontalAlignment(SwingConstants.LEFT);
        toolConnection.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.TERMINAL));
        toolConnection.setFocusable(false);
        toolConnection.setVisible(false);
        toolConnection.setSelected(true);
        toolConnection.setMinimumSize(new Dimension(64, 26));
        toolConnection.setMaximumSize(new Dimension(340, Integer.MAX_VALUE));
        toolConnection.addActionListener(event -> showToolConnectionPopup());
        labels.add(toolConnection);
        labels.add(Box.createHorizontalGlue());
        header.add(labels, BorderLayout.CENTER);
        JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        headerActions.setOpaque(false);
        JButton dockBottom = button(WorkbenchIcon.Kind.DOCK, "workspace.moveToolBottom", this::moveToolBottom);
        dockBottom.setName("workspace.moveToolBottom");
        headerActions.add(dockBottom);
        maximizeToolButton = button(WorkbenchIcon.Kind.MAXIMIZE, "workspace.maximizeTool", this::toggleMaximizedTool);
        maximizeToolButton.setName("workspace.maximizeTool");
        headerActions.add(maximizeToolButton);
        JButton hideRight = button(WorkbenchIcon.Kind.HIDE, "workspace.hideTools", this::toggleRightToolWindow);
        hideRight.setName("workspace.hideRightTool");
        headerActions.add(hideRight);
        addToolCloseButton(headerActions, ToolDockState.Anchor.RIGHT);
        header.add(headerActions, BorderLayout.EAST);
        rightToolDock.add(header, BorderLayout.NORTH);
        rightDockBody.setOpaque(false);
        rightDockBody.setBorder(BorderFactory.createEmptyBorder(2, 4, 4, 4));
        rightToolDock.add(rightDockBody, BorderLayout.CENTER);
        rightToolDock.setName("right.toolWindow");
        rightToolDock.setMinimumSize(new Dimension(180, 0));
        rightToolDock.setVisible(false);
        rightDockContainer.add(rightToolDock, BorderLayout.CENTER);
        installToolDrag(rightDockTitle, () -> rightKey);
        installToolDrag(header, () -> rightKey);
        bottomRightDock.setName("workspace.bottomRightDock");
        JPanel otherHeader = new JPanel(new BorderLayout()); otherHeader.setOpaque(false);
        otherHeader.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 4));
        otherHeader.add(bottomHeaderContent(bottomRightTitle, bottomRightSummary), BorderLayout.CENTER);
        JPanel otherActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 1)); otherActions.setOpaque(false);
        JButton hide = button(WorkbenchIcon.Kind.HIDE, "workspace.hideTools", () -> hideDock(ToolDockState.Anchor.BOTTOM_RIGHT));
        hide.setName("workspace.hideBottomRight"); otherActions.add(hide);
        addToolCloseButton(otherActions, ToolDockState.Anchor.BOTTOM_RIGHT);
        otherHeader.add(otherActions, BorderLayout.EAST);
        installToolDrag(bottomRightTitle, () -> bottomRightKey);
        installToolDrag(otherHeader, () -> bottomRightKey);
        bottomRightDock.add(otherHeader, BorderLayout.NORTH);
        bottomRightBody.setOpaque(false); bottomRightDock.add(bottomRightBody);
        bottomSplit.setName("workspace.bottomSplit");
        bottomSplit.setBorder(BorderFactory.createEmptyBorder()); bottomSplit.setOpaque(false);
        bottomSplit.setResizeWeight(.5); bottomSplit.setContinuousLayout(true);
        bottomSplit.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, event -> {
            if (!layingOutTools && bottomSplit.getWidth() > 0) {
                toolLayout.bottomPercent = Math.max(15, Math.min(85, bottomSplit.getDividerLocation() * 100 / bottomSplit.getWidth()));
                saveLayoutTimer.restart();
            }
        });
        vertical.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, event -> {
            if (activeProgram == null && !layingOutTools && !vertical.isLayingOut() && vertical.getBottomComponent() != null && vertical.getHeight() > 0) {
                toolLayout.height = Math.max(MIN_MONITOR_DOCK_HEIGHT, vertical.getHeight() - vertical.getDividerLocation() - 4);
                if (toolWindowVisible && bottomLeftKey != null) toolLayout.heights.put(bottomLeftKey, toolLayout.height);
                if (bottomRightWindowVisible && bottomRightKey != null) toolLayout.heights.put(bottomRightKey, toolLayout.height);
                dockHeight = toolLayout.height; saveLayoutTimer.restart();
            }
        });
        mainSplit.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, event -> {
            if (activeProgram == null && !layingOutTools && !mainSplit.isLayingOut() && rightToolWindowVisible && !rightToolMaximized && mainSplit.getWidth() > 0) {
                toolLayout.width = Math.max(180, mainSplit.getWidth() - mainSplit.getDividerLocation() - 4);
                rightDockWidth = toolLayout.width;
                if (rightKey != null) toolLayout.widths.put(rightKey, toolLayout.width);
                saveLayoutTimer.restart();
            }
        });
        split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, event -> {
            if (SystemInfo.isWindows && split.isLayingOut()) return;
            if (!layingOutTools && sidebarVisible && split.getDividerLocation() > 0) {
                toolLayout.sidebar = split.getDividerLocation(); saveLayoutTimer.restart();
            }
        });
    }

    private void moveToolBottom() { moveTool(rightKey, ToolDockState.Anchor.BOTTOM_LEFT); }

    void moveTool(String key, ToolDockState.Anchor anchor) {
        if (key == null) return;
        if (rightToolMaximized) { rightToolMaximized = false; updateRightDockWidth(true); }
        toolLayout.positions.put(key, anchor);
        if (key.equals(rightKey)) rightToolWindowVisible = false;
        if (key.equals(bottomLeftKey)) bottomLeftKey = null;
        if (key.equals(bottomRightKey)) bottomRightKey = null;
        showDockedTool(key); persistToolLayout();
    }

    private Rectangle dockBounds(Component component) {
        return component != null && component.isShowing() ? SwingUtilities.convertRectangle(component.getParent(),component.getBounds(),workspaceCards) : null;
    }

    private ToolDropGeometry dropGeometry() {
        Component bottom=vertical.getBottomComponent();
        return new ToolDropGeometry(new Rectangle(0,0,workspaceCards.getWidth(),workspaceCards.getHeight()),
                dockBounds(bottom),bottom==bottomSplit?dockBounds(toolDock):null,bottom==bottomSplit?dockBounds(bottomRightDock):null,
                dockBounds(rightToolDock),rightDockWidth);
    }

    private JPanel stripeHost(ToolDockState.Anchor anchor) {
        return switch(anchor){case RIGHT->rightToolNavigationHost;case BOTTOM_LEFT->leftBottomStripe;case BOTTOM_RIGHT->rightBottomStripe;};
    }

    private int updateStripeDrop(ToolDockState.Anchor anchor,Point screenPoint) {
        JPanel host=stripeHost(anchor);
        Point point=new Point(screenPoint);SwingUtilities.convertPointFromScreen(point,host);
        int index=0;
        for(Component child:host.getComponents())if(child instanceof JButton button
                && button.getClientProperty("jlshell.toolKey") instanceof String key && !key.equals(draggingToolKey)) {
            if(point.y>=button.getY()+button.getHeight()/2)index++;
        }
        if(host!=dropStripeHost || index!=dropStripeIndex || stripeDropSlot.getParent()!=host) {
            clearStripeDrop();dropStripeHost=host;dropStripeIndex=index;
            int position=0,seen=0;
            while(position<host.getComponentCount()){
                Component child=host.getComponent(position);
                if(child instanceof JButton button && button.getClientProperty("jlshell.toolKey") instanceof String key
                        && !key.equals(draggingToolKey)) {if(seen++==index)break;}
                position++;
            }
            host.add(stripeDropSlot,position);host.revalidate();frame.validate();
            rightRail.doLayout();leftRail.doLayout();host.doLayout();host.repaint();
        }
        return index;
    }

    private void clearStripeDrop() {
        if(stripeDropSlot.getParent()!=null){Container parent=stripeDropSlot.getParent();parent.remove(stripeDropSlot);parent.revalidate();parent.repaint();}
        dropStripeHost=null;dropStripeIndex=-1;
    }

    private void commitToolDrop(String key,ToolDropGeometry.Target target,int index) {
        Component current=tabViews.get(viewTabs.get(tabs.getSelectedComponent()));
        if(!(current instanceof SwingSessionView currentSession)||!stripeKeys(currentSession,toolLayout.anchor(key)).contains(key))return;
        ToolDockState.Anchor anchor=target.anchor();
        if (currentSession.toolIndex(key) >= 0) moveTool(key,anchor);
        else toolLayout.positions.put(key, anchor);
        // The previewed insertion index becomes the saved order, including moves within one stripe.
        List<String> order=new ArrayList<>(toolLayout.positions.keySet());order.remove(key);
        Component active=tabViews.get(viewTabs.get(tabs.getSelectedComponent()));
        if(active instanceof SwingSessionView session){
            for(var location:ToolDockState.Anchor.values())for(String peer:stripeKeys(session,location))if(!peer.equals(key)&&!order.contains(peer))order.add(peer);
            List<String> peers=new ArrayList<>(stripeKeys(session,anchor));peers.remove(key);
            int at=index<peers.size()?order.indexOf(peers.get(index)):order.size();
            if(at<0)at=order.size();order.add(at,key);
            var positions=new LinkedHashMap<String,ToolDockState.Anchor>();
            for(String tool:order)positions.put(tool,toolLayout.anchor(tool));
            toolLayout.positions.clear();toolLayout.positions.putAll(positions);
        }
        syncToolWindow();persistToolLayout();
    }

    private void installToolDrag(JComponent component,java.util.function.Supplier<String> key) {
        if(Boolean.TRUE.equals(component.getClientProperty("jlshell.toolDrag")))return;
        component.putClientProperty("jlshell.toolDrag",true);
        MouseAdapter drag=new MouseAdapter(){
            Point start;boolean dragging,stripeDrop;int generation,index;ToolDropGeometry.Target target;
            public void mousePressed(MouseEvent event){if(SwingUtilities.isLeftMouseButton(event)){
                if(toolDragSource!=null)cancelToolDrag();
                start=event.getLocationOnScreen();generation=dockDragGeneration;
                dragging=false;stripeDrop=false;target=null;
            }}
            public void mouseDragged(MouseEvent event){
                if(generation!=dockDragGeneration||start==null||key.get()==null||start.distance(event.getLocationOnScreen())<8)return;
                if(!dragging){
                    toolDragSource=component;toolDragCursor=component.getCursor();draggingToolKey=key.get();
                    Component active = tabViews.get(viewTabs.get(tabs.getSelectedComponent()));
                    String title = active instanceof SwingSessionView session ? session.toolTitle(draggingToolKey) : "";
                    toolDragFeedback.begin(title, toolIcon(draggingToolKey));
                    Toolkit.getDefaultToolkit().addAWTEventListener(toolDragEventListener,
                            AWTEvent.MOUSE_EVENT_MASK | AWTEvent.WINDOW_FOCUS_EVENT_MASK);
                    component.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                    for(Component child:stripeHost(toolLayout.anchor(draggingToolKey)).getComponents())if(child instanceof AbstractButton button
                            && draggingToolKey.equals(button.getClientProperty("jlshell.toolKey"))){
                        draggedStripeButton=button;button.putClientProperty("jlshell.draggingTool",true);button.repaint();break;
                    }
                }
                dragging=true;
                if(component instanceof AbstractButton button){button.getModel().setArmed(false);button.getModel().setPressed(false);}
                Point screen=event.getLocationOnScreen(),point=new Point(screen);SwingUtilities.convertPointFromScreen(point,workspaceCards);
                Point right=new Point(screen);SwingUtilities.convertPointFromScreen(right,rightRail);
                Point left=new Point(screen);SwingUtilities.convertPointFromScreen(left,leftRail);
                ToolDockState.Anchor stripe=rightRail.contains(right)?(right.y>rightRail.getHeight()/2?ToolDockState.Anchor.BOTTOM_RIGHT:ToolDockState.Anchor.RIGHT)
                        :leftRail.contains(left)&&left.y>leftRail.getHeight()/2?ToolDockState.Anchor.BOTTOM_LEFT:null;
                stripeDrop=stripe!=null;
                target=dropGeometry().resolve(point,stripe);
                if(target==null)clearStripeDrop();else index=updateStripeDrop(target.anchor(),screen);
                String hint=text(target==null?"workspace.dragCancel":target.anchor()==ToolDockState.Anchor.RIGHT?"workspace.moveToolRight"
                        :target.anchor()==ToolDockState.Anchor.BOTTOM_LEFT?"workspace.moveToolBottomLeft":"workspace.moveToolBottomRight");
                toolDragFeedback.move(screen, hint, target != null && target.anchor() == ToolDockState.Anchor.BOTTOM_LEFT);
                if (target == null) {
                    dockPreview.setVisible(false);
                } else {
                    var layer = frame.getLayeredPane();
                    Rectangle bounds = SwingUtilities.convertRectangle(workspaceCards, target.bounds(), layer);
                    if (!bounds.equals(dockPreview.getBounds())) dockPreview.setBounds(bounds);
                    if (dockPreview.getParent() == null) layer.add(dockPreview, JLayeredPane.DRAG_LAYER);
                    dockPreview.setVisible(true);
                }
            }
            public void mouseReleased(MouseEvent event){
                String tool=draggingToolKey;endToolDrag();
                if(generation==dockDragGeneration&&dragging&&target!=null&&(stripeDrop||target.anchor()!=toolLayout.anchor(tool)))commitToolDrop(tool,target,index);
                start=null;dragging=false;target=null;
            }
        };
        component.addMouseListener(drag);component.addMouseMotionListener(drag);
    }

    void cancelToolDrag() { dockDragGeneration++; endToolDrag(); }

    private boolean isOwnedByWorkbench(Window window) {
        for (Window current = window; current != null; current = current.getOwner()) {
            if (current == frame) return true;
        }
        return false;
    }

    private void forwardToolDragEvent(MouseEvent event) {
        JComponent source = toolDragSource;
        if (source == null) return;
        if (!source.isShowing()) { cancelToolDrag(); return; }
        Point point = event.getLocationOnScreen();
        SwingUtilities.convertPointFromScreen(point, source);
        source.dispatchEvent(new MouseEvent(source, event.getID(), event.getWhen(), event.getModifiersEx(), point.x, point.y,
                event.getXOnScreen(), event.getYOnScreen(), event.getClickCount(), event.isPopupTrigger(), event.getButton()));
    }

    private void endToolDrag() {
        Toolkit.getDefaultToolkit().removeAWTEventListener(toolDragEventListener);
        toolDragFeedback.close();clearStripeDrop();
        if(draggedStripeButton!=null){draggedStripeButton.putClientProperty("jlshell.draggingTool",false);draggedStripeButton.repaint();}
        draggedStripeButton=null;draggingToolKey=null;
        if (dockPreview.getParent() instanceof JLayeredPane layer) {
            layer.remove(dockPreview);
            layer.repaint(dockPreview.getBounds());
        }
        if (toolDragSource != null) toolDragSource.setCursor(toolDragCursor);
        toolDragSource = null; toolDragCursor = null;
    }

    private void toggleRightToolWindow() {
        if (rightToolWindowVisible) hideDock(ToolDockState.Anchor.RIGHT); else showDockedTool(rightKey);
    }

    private boolean dockVisible(ToolDockState.Anchor anchor) {
        return switch (anchor) { case RIGHT -> rightToolWindowVisible; case BOTTOM_LEFT -> toolWindowVisible; case BOTTOM_RIGHT -> bottomRightWindowVisible; };
    }

    private String dockSelection(ToolDockState.Anchor anchor) {
        return switch (anchor) { case RIGHT -> rightKey; case BOTTOM_LEFT -> bottomLeftKey; case BOTTOM_RIGHT -> bottomRightKey; };
    }

    private void hideDock(ToolDockState.Anchor anchor) {
        switch (anchor) {
            case RIGHT -> rightToolWindowVisible = false;
            case BOTTOM_LEFT -> toolWindowVisible = false;
            case BOTTOM_RIGHT -> bottomRightWindowVisible = false;
        }
        syncToolWindow(); persistToolLayout();
    }

    private void toggleDockedTool(String key) {
        ToolDockState.Anchor anchor = toolLayout.anchor(key);
        if (dockVisible(anchor) && key.equals(dockSelection(anchor)) && (!rightToolMaximized || anchor == ToolDockState.Anchor.RIGHT)) hideDock(anchor);
        else showDockedTool(key);
    }

    private void toggleMaximizedTool() {
        if (!rightToolWindowVisible) return;
        if (!rightToolMaximized) rightDockRestoreDivider = mainSplit.getDividerLocation();
        rightToolMaximized = !rightToolMaximized;
        updateRightDockWidth(true);
        root.revalidate(); root.repaint();
    }

    private void updateRightDockWidth(boolean open) {
        if (activeProgram != null) return;
        boolean previous = layingOutTools;
        layingOutTools = true;
        try {
            layoutRightDockWidth(open);
            fitWindowsSidebar();
        }
        finally { layingOutTools = previous; }
    }

    private void layoutRightDockWidth(boolean open) {
        if (open && rightToolMaximized) {
            if (rightDockContainer.getParent() != maximizedWorkspace) {
                mainSplit.setRightComponent(null);
                horizontalDock.remove(rightDockContainer);
                maximizedWorkspace.add(rightDockContainer, BorderLayout.CENTER);
                split.setLeftComponent(null);
                maximizedSplit.setLeftComponent(sidebar);
                maximizedSplit.setDividerSize(sidebarVisible ? 4 : 0);
                maximizedSplit.setDividerLocation(sidebarVisible ? sidebarWidth : 0);
            }
            rightToolDock.setVisible(true);
            ((CardLayout) workspaceCards.getLayout()).show(workspaceCards, "maximizedTool");
            updateMaximizeToolButton();
            return;
        }
        boolean restoring = rightDockContainer.getParent() == maximizedWorkspace;
        int restoreSidebarWidth = sidebarWidth;
        if (restoring) {
            rightToolMaximized = false;
            maximizedWorkspace.remove(rightDockContainer);
            maximizedSplit.setLeftComponent(null);
            split.setLeftComponent(sidebar);
            split.setDividerSize(sidebarVisible ? 4 : 0);
            split.setDividerLocation(sidebarVisible ? restoreSidebarWidth : 0);
        }
        rightToolMaximized = false;
        updateMaximizeToolButton();
        rightToolDock.setVisible(open);
        if (open) {
            if (mainSplit.getRightComponent() != rightDockContainer) mainSplit.setRightComponent(rightDockContainer);
        } else if (mainSplit.getRightComponent() != null) mainSplit.setRightComponent(null);
        mainSplit.setDividerSize(open ? 4 : 0);
        mainSplit.setEnabled(open);
        if (open) sizeRightDock(restoreSidebarWidth, restoring ? rightDockRestoreDivider : -1);
        else rightDockContainer.setPreferredSize(new Dimension(0, 0));
        if (restoring) split.setDividerLocation(sidebarVisible ? restoreSidebarWidth : 0);
        mainSplit.revalidate();
        horizontalDock.revalidate();
        // CardLayout.show 会立即校验布局；必须先完成两层分隔位置恢复。
        ((CardLayout) workspaceCards.getLayout()).show(workspaceCards, "normal");
        if (restoring) {
            // BasicSplitPaneUI 在子组件重新挂载并改变宽度的首轮布局中按 resizeWeight 分配空间。
            // 外层尺寸稳定后再次应用用户宽度，避免该轮布局把它重置为侧栏的 minimumSize。
            mainSplit.doLayout();
            split.setDividerLocation(sidebarVisible ? restoreSidebarWidth : 0);
            split.doLayout();
        }
    }

    private void sizeRightDock(int leftSidebarWidth, int restoreLocation) {
        int railWidth = 0; // 导航轨道在工作区分隔条之外。
        int width = mainSplit.getWidth();
        if (SystemInfo.isWindows) leftSidebarWidth = windowsSidebarWidth(width, leftSidebarWidth, true);
        int available = Math.max(180, width - (sidebarVisible ? leftSidebarWidth : 0) - 240 - railWidth);
        int target = rightDockContainerWidth(Math.min(available, Math.max(180, rightDockWidth - railWidth)), railWidth);
        if (!rightDockContainer.isPreferredSizeSet() || rightDockContainer.getPreferredSize().width != target) {
            rightDockContainer.setPreferredSize(new Dimension(target, 0));
        }
        if (width <= 0) return;
        int location = restoreLocation >= 0 ? restoreLocation : width - target - mainSplit.getDividerSize();
        // 侧栏在铺满期间可能被拉宽；还原时给终端保留最小宽度，不能用旧的外层分隔位置挤窄侧栏。
        int minimumLeft = workspace.getMinimumSize().width + (sidebarVisible ? leftSidebarWidth + split.getDividerSize() : 0);
        int maximumLeft = Math.max(workspace.getMinimumSize().width, width - RIGHT_DOCK_RESERVE);
        int divider = Math.max(Math.min(minimumLeft, maximumLeft), Math.min(location, maximumLeft));
        if (mainSplit.getDividerLocation() != divider) mainSplit.setDividerLocation(divider);
    }

    private void updateMaximizeToolButton() {
        maximizeToolButton.setIcon(new WorkbenchIcon(rightToolMaximized ? WorkbenchIcon.Kind.RESTORE : WorkbenchIcon.Kind.MAXIMIZE));
        String label = text(rightToolMaximized ? "workspace.restoreTool" : "workspace.maximizeTool");
        maximizeToolButton.setToolTipText(label);
        maximizeToolButton.getAccessibleContext().setAccessibleName(label);
        toolConnection.setVisible(rightToolMaximized);
    }

    static int rightDockContentWidth(int mainWidth, int leftSidebarWidth, int railWidth, int dividerWidths, boolean pluginList) {
        int half = rightDockContentWidth(mainWidth, leftSidebarWidth, railWidth, dividerWidths);
        return pluginList ? Math.min(320, half) : half;
    }

    static int rightDockContentWidth(int mainWidth, int leftSidebarWidth, int railWidth, int dividerWidths) {
        int workspaceWidth = Math.max(0, mainWidth - leftSidebarWidth - railWidth - dividerWidths);
        return Math.max(180, workspaceWidth / 2);
    }

    static int rightDockContainerWidth(int contentWidth, int railWidth) {
        return Math.max(0, contentWidth) + Math.max(0, railWidth);
    }

    /** 下方仅承载原有文件、插件及监控页面；终端始终留在主工作区。 */
    public void toggleToolWindow() {
        if (toolWindowVisible) hideDock(ToolDockState.Anchor.BOTTOM_LEFT); else showDockedTool(bottomLeftKey == null ? "monitor" : bottomLeftKey);
    }

    private void releaseToolWindow() {
        if (toolWindowOwner == null) return;
        if (toolDock.getHeight() > 0) dockHeight = Math.max(MIN_MONITOR_DOCK_HEIGHT, toolDock.getHeight());
        dockBody.removeAll();
        bottomRightBody.removeAll();
        bottomLeftSummary.removeAll(); bottomRightSummary.removeAll();
        toolWindowOwner = null;
    }

    private List<String> tools(SwingSessionView session, ToolDockState.Anchor anchor) {
        List<String> keys = new ArrayList<>(); keys.add("monitor");
        for (var option : session.toolPageOptions()) { String key = session.toolKey(option.index()); if (key != null) keys.add(key); }
        for(String key:keys) if(!toolLayout.positions.containsKey(key)) {
            var options=session.toolOptions(key);
            if(options!=null) {
                toolLayout.positions.put(key,ToolDockState.Anchor.valueOf(options.anchor().name()));
            }
        }
        List<String> ordered = new ArrayList<>(toolLayout.positions.keySet());
        for (String key : keys) if (!ordered.contains(key)) ordered.add(key);
        return ordered.stream().filter(keys::contains).filter(key -> toolLayout.anchor(key) == anchor).toList();
    }

    private Icon toolIcon(String key) {
        Component active = tabViews.get(viewTabs.get(tabs.getSelectedComponent()));
        if (active instanceof SwingSessionView session && key != null && key.startsWith("plugin:")) {
            Icon pageIcon = session.pluginToolIcon(key);
            if (pageIcon != null) return pageIcon;
            for (Component child : session.toolNavigation().getComponents()) if (child instanceof JToggleButton source
                    && (key.equals(source.getClientProperty("jlshell.pluginKey"))
                    || source.getClientProperty("jlshell.pageIndex") instanceof Integer index && index >= 0
                    && key.equals(session.toolKey(index)))) return source.getIcon();
            return PluginIcons.icon(session.toolTitle(key), null, 18, true);
        }
        return new WorkbenchIcon("monitor".equals(key) ? WorkbenchIcon.Kind.MONITOR : "files".equals(key)
                ? WorkbenchIcon.Kind.FOLDER : WorkbenchIcon.Kind.PLUGIN);
    }

    private void updateDockTitle(JLabel title, SwingSessionView session, String key) {
        String name = key == null ? "" : session.toolTitle(key);
        title.setText(name);
        title.setIcon(key == null ? null : toolIcon(key));
        title.setToolTipText(key == null ? null : name + " · " + tabs.getTitleAt(tabs.getSelectedIndex()));
    }

    private String fillBottom(SwingSessionView session, ToolDockState.Anchor anchor, String selected,
                              JLabel title, JPanel summary, JPanel body) {
        List<String> keys = tools(session, anchor);
        if (!keys.contains(selected)) selected = keys.isEmpty() ? null : keys.getFirst();
        updateDockTitle(title, session, selected);
        toolCloseButtons.get(anchor).setVisible(session.canCloseTool(selected));

        Component content = selected == null || !dockVisible(anchor) ? null : session.toolComponent(selected);
        JComponent headerDetails = content != null && "monitor".equals(selected) ? session.monitorSummary() : null;
        if (content instanceof SwingSftpBrowser browser) {
            browser.setBottomDocked(true);
            headerDetails = browser.bottomToolbar();
        }
        if ((summary.getComponentCount() == 0 ? null : summary.getComponent(0)) != headerDetails) {
            summary.removeAll();
            if (headerDetails != null) summary.add(headerDetails);
        }
        if ((body.getComponentCount() == 0 ? null : body.getComponent(0)) != content) {
            body.removeAll();
            if (content != null) {
                body.add(content, BorderLayout.CENTER);
                content.setVisible(true);
            }
        }
        return selected;
    }

    private void publishPluginLayout(Component component, ToolDockState.Anchor anchor, boolean maximized) {
        if(component instanceof JComponent swing && swing.getClientProperty("jlshell.hostExtensions") instanceof com.jlshell.plugin.loader.ScopedHostExtensions host) {
            var position=com.jlshell.plugin.api.host.HostExtensions.Anchor.valueOf(anchor.name());
            swing.putClientProperty("jlshell.dockAnchor",position);
            swing.putClientProperty("jlshell.maximized",maximized);
            host.publishLayout(new com.jlshell.plugin.api.host.HostExtensions.Layout(position,swing.getWidth(),swing.getHeight(),swing.isShowing(),maximized));
        }
        if(component instanceof Container container) for(Component child:container.getComponents()) publishPluginLayout(child,anchor,maximized);
    }

    private void syncToolWindow() {
        if (layingOutTools || activeProgram != null) return;
        layingOutTools = true;
        try {
            for (JTabbedPane group : workspaceSplits.groups()) { group.putClientProperty("JLShell.activeGroup", group == tabs); group.repaint(); }
            Component view = tabViews.get(viewTabs.get(tabs.getSelectedComponent()));
            toolStripe.setEnabled(view instanceof SwingSessionView);
            if (!(view instanceof SwingSessionView session)) {
                releaseToolWindow(); vertical.setBottomComponent(null); vertical.setDividerSize(0);
            } else {
                toolWindowOwner = view;
                bottomLeftKey = fillBottom(session, ToolDockState.Anchor.BOTTOM_LEFT, bottomLeftKey, bottomLeftTitle, bottomLeftSummary, dockBody);
                bottomRightKey = fillBottom(session, ToolDockState.Anchor.BOTTOM_RIGHT, bottomRightKey, bottomRightTitle, bottomRightSummary, bottomRightBody);
                boolean leftOpen = toolWindowVisible && bottomLeftKey != null;
                boolean rightOpen = bottomRightWindowVisible && bottomRightKey != null;
                Component bottom = !leftOpen ? bottomRightDock : !rightOpen ? toolDock : bottomSplit;
                if (bottom == bottomSplit) { bottomSplit.setLeftComponent(toolDock); bottomSplit.setRightComponent(bottomRightDock); bottomSplit.setDividerLocation(toolLayout.bottomPercent / 100.0); }
                boolean open = leftOpen || rightOpen;
                vertical.setBottomComponent(open ? bottom : null); vertical.setDividerSize(open ? 4 : 0);
                if (open) {
                    int leftHeight = leftOpen ? preferredToolSize(session, bottomLeftKey, dockBody, false) : 0;
                    int rightHeight = rightOpen ? preferredToolSize(session, bottomRightKey, bottomRightBody, false) : 0;
                    dockHeight = Math.max(leftHeight, rightHeight);
                    vertical.setDividerLocation(Math.max(150, vertical.getHeight() - dockHeight - 4));
                    vertical.doLayout();
                    if (bottom == bottomSplit) bottomSplit.setDividerLocation(toolLayout.bottomPercent / 100.0);
                }
            }
            syncRightToolWindow(); root.revalidate(); root.repaint();
        } finally { layingOutTools = false; }
    }

    private List<String> stripeKeys(SwingSessionView session, ToolDockState.Anchor anchor) {
        List<String> available = new ArrayList<>();
        for (ToolDockState.Anchor location : ToolDockState.Anchor.values()) available.addAll(tools(session, location));
        for (Component child : session.toolNavigation().getComponents())
            if (child instanceof JToggleButton source && source.getClientProperty("jlshell.pluginKey") instanceof String key
                    && !available.contains(key)) available.add(key);
        List<String> ordered = new ArrayList<>(toolLayout.positions.keySet());
        for (String key : available) if (!ordered.contains(key)) ordered.add(key);
        return ordered.stream().filter(available::contains).filter(key -> toolLayout.anchor(key) == anchor).toList();
    }

    private void rebuildStripe(SwingSessionView session, ToolDockState.Anchor anchor, JPanel host) {
        host.removeAll();
        for (String key : stripeKeys(session, anchor)) {
            int index = session.toolIndex(key);
            JToggleButton lazy = null;
            if (index < 0) for (Component child : session.toolNavigation().getComponents())
                if (child instanceof JToggleButton source && key.equals(source.getClientProperty("jlshell.pluginKey"))) { lazy = source; break; }
            if (index < 0 && lazy == null) continue;
            JToggleButton shortcut = lazy;
            JButton button = "monitor".equals(key) ? toolStripe : new HeaderButton(shortcut == null ? toolIcon(key) : shortcut.getIcon());
            button.setName("workspace.stripe." + key);button.putClientProperty("jlshell.toolKey",key);
            String title = shortcut == null ? session.toolTitle(key) : shortcut.getToolTipText();
            button.setFocusable(false); button.setToolTipText(title);
            button.getAccessibleContext().setAccessibleName(title);
            button.putClientProperty("JButton.buttonType", "toolBarButton");
            button.setSelected(dockVisible(anchor) && key.equals(dockSelection(anchor)));
            if (button != toolStripe) button.addActionListener(event -> {
                int page = session.toolIndex(key);
                if (page < 0) { if (shortcut != null) shortcut.doClick(); }
                else { session.selectToolPage(page); toggleDockedTool(key); }
            });
            installToolDrag(button, () -> key); addStripe(host, button);
        }
        host.revalidate(); host.repaint();
    }

    private void syncRightToolWindow() {
        Object id = viewTabs.get(tabs.getSelectedComponent());
        Component view = tabViews.get(id);
        if (!(view instanceof SwingSessionView session)) {
            rightToolWindowOwner = null; rightToolWindowVisible = false;
            toolCloseButtons.get(ToolDockState.Anchor.RIGHT).setVisible(false);
            rightToolNavigationHost.removeAll(); leftBottomStripe.removeAll(); rightBottomStripe.removeAll();
            rightDockBody.removeAll(); rightDockContainer.setVisible(false);
            updateRightDockWidth(false); return;
        }
        if (rightToolWindowOwner != session && rightToolMaximized && rightToolWindowOwner instanceof SwingSessionView previous) {
            session.followToolPage(previous); rightKey = session.toolKey(session.selectedPageIndex());
        }
        rightToolWindowOwner = session; rightDockContainer.setVisible(true);
        List<String> keys = tools(session, ToolDockState.Anchor.RIGHT);
        if (!keys.contains(rightKey)) rightKey = keys.isEmpty() ? null : keys.getFirst();
        rightToolPageIndex = rightKey == null ? -1 : session.toolIndex(rightKey);
        boolean open = rightToolWindowVisible && rightKey != null;
        toolCloseButtons.get(ToolDockState.Anchor.RIGHT).setVisible(open && session.canCloseTool(rightKey));
        if (open) {
            updateDockTitle(rightDockTitle, session, rightKey);
            toolConnection.setText(tabs.getTitleAt(tabs.getSelectedIndex()));
            toolConnection.setToolTipText(toolConnection.getText() + " · " + tabConnectionSummaries.getOrDefault(id, ""));
            Component content = session.toolComponent(rightKey);
            if ("monitor".equals(rightKey)) session.restoreMonitorSummary();
            if (content instanceof SwingSftpBrowser browser) browser.setBottomDocked(false);
            if (rightDockBody.getComponentCount() != 1 || content == null || rightDockBody.getComponent(0) != content) {
                rightDockBody.removeAll(); if (content != null) { rightDockBody.add(content); content.setVisible(true); }
            }
            rightDockWidth = preferredToolSize(session, rightKey, rightDockBody, true);
        } else rightDockBody.removeAll();
        updateRightDockWidth(open);
        rebuildStripe(session, ToolDockState.Anchor.RIGHT, rightToolNavigationHost);
        rebuildStripe(session, ToolDockState.Anchor.BOTTOM_LEFT, leftBottomStripe);
        rebuildStripe(session, ToolDockState.Anchor.BOTTOM_RIGHT, rightBottomStripe);
        rightRail.revalidate(); leftRail.revalidate(); rightRail.repaint(); leftRail.repaint();
        rightDockBody.revalidate(); rightDockBody.repaint();
        publishPluginLayout(rightDockBody,ToolDockState.Anchor.RIGHT,rightToolMaximized);
        publishPluginLayout(dockBody,ToolDockState.Anchor.BOTTOM_LEFT,false);
        publishPluginLayout(bottomRightBody,ToolDockState.Anchor.BOTTOM_RIGHT,false);
    }

    private int preferredToolSize(SwingSessionView session, String key, JPanel body, boolean horizontal) {
        Component content = body.getComponentCount() == 1 ? body.getComponent(0) : null;
        Insets insets = body.getInsets();
        int chrome = horizontal ? insets.left + insets.right : insets.top + insets.bottom;
        Container dock = body.getParent();
        if (!horizontal && dock != null && dock.getLayout() instanceof BorderLayout border) {
            Component header = border.getLayoutComponent(BorderLayout.NORTH);
            if (header != null) chrome += header.getPreferredSize().height;
        }
        if (content instanceof SwingPluginPage page) {
            Dimension pageSize = page.getPreferredSize(), viewSize = page.viewContent().getPreferredSize();
            chrome += Math.max(0, horizontal ? pageSize.width - viewSize.width : pageSize.height - viewSize.height);
            content = page.viewContent();
        }
        return toolLayout.preferredSize(key, session.toolOptions(key), content, horizontal,
                chrome);
    }

    private com.jlshell.ui.swing.idea.IdeaListPopup popupMenu(List<SwingMenuBridge.Item> specs) {
        return new com.jlshell.ui.swing.idea.IdeaListPopup(menuRows(specs), 320, false, "");
    }

    public void close() {
        pendingLayout = null;
        if (shutdownLayoutSnapshot == null)
            captureLayoutForShutdown().forEach(actions.setSetting());
        status.close();
        searchDelay.stop();
        endToolDrag();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener("permanentFocusOwner", groupFocus);
        if (saveLayoutTimer.isRunning()) persistToolLayout();
        persistWindowSize();
        saveWindowSizeTimer.stop();
        saveLayoutTimer.stop();
        tabDrags.values().forEach(TabDragController::close);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(shortcutDispatcher);
        retainProgramWorkspaces(Set.of());
        for (Object id : List.copyOf(tabViews.keySet())) removeTab(id);
        ToolTipManager.sharedInstance().unregisterComponent(tree);
        MacMenuBridge.uninstall(appMenuBar);
        frame.dispose();
    }

    private final class SidebarTransferHandler extends TransferHandler {
        private final java.awt.datatransfer.DataFlavor flavor =
                new java.awt.datatransfer.DataFlavor("application/x-java-jvm-local-objectref;class=java.util.List", "JLShell connection tree");

        private final java.awt.datatransfer.DataFlavor idsFlavor = new java.awt.datatransfer.DataFlavor(
                "application/x-jlshell-connection-ids;class=java.lang.String", "JLShell connections");

        public int getSourceActions(JComponent source) { return COPY_OR_MOVE; }

        protected java.awt.datatransfer.Transferable createTransferable(JComponent source) {
            List<SidebarItem> items = selectedItems();
            if (items.isEmpty()) return null;
            boolean folder = items.getFirst() instanceof SidebarItem.FolderItem;
            if (items.stream().anyMatch(item -> (item instanceof SidebarItem.FolderItem) != folder)) return null;
            String ids = items.stream().filter(SidebarItem.ConnectionItem.class::isInstance)
                    .map(SidebarItem.ConnectionItem.class::cast)
                    .filter(c -> c.connectionType() == ConnectionType.SSH)
                    .map(c -> String.valueOf(c.id())).collect(java.util.stream.Collectors.joining("\n"));
            return new java.awt.datatransfer.Transferable() {
                public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                    return ids.isEmpty() ? new java.awt.datatransfer.DataFlavor[]{flavor}
                            : new java.awt.datatransfer.DataFlavor[]{flavor, idsFlavor};
                }
                public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor requested) {
                    return flavor.equals(requested) || !ids.isEmpty() && idsFlavor.equals(requested);
                }
                public Object getTransferData(java.awt.datatransfer.DataFlavor requested) throws java.awt.datatransfer.UnsupportedFlavorException {
                    if (idsFlavor.equals(requested) && !ids.isEmpty()) return ids;
                    if (!isDataFlavorSupported(requested)) throw new java.awt.datatransfer.UnsupportedFlavorException(requested);
                    return items;
                }
            };
        }

        private record Target(DefaultMutableTreeNode parent, int index) {
            String folder() {
                return parent.getUserObject() instanceof SidebarItem.FolderItem f ? f.id() : null;
            }
        }

        private Target target(JTree.DropLocation location) {
            var node = (DefaultMutableTreeNode) (location.getPath() == null
                    ? tree.getModel().getRoot() : location.getPath().getLastPathComponent());
            if (node.getUserObject() instanceof SidebarItem.ConnectionItem) {
                var parent = (DefaultMutableTreeNode) node.getParent();
                Rectangle row = tree.getPathBounds(location.getPath());
                int after = row != null && location.getDropPoint().y >= row.getCenterY() ? 1 : 0;
                return new Target(parent, parent.getIndex(node) + after);
            }
            return new Target(node, location.getChildIndex() < 0 ? node.getChildCount() : location.getChildIndex());
        }

        public boolean canImport(TransferSupport support) { return drop(support, false); }
        public boolean importData(TransferSupport support) { return drop(support, true); }

        private boolean drop(TransferSupport support, boolean commit) {
            if (!support.isDrop() || !support.isDataFlavorSupported(flavor) || !search.getText().isBlank()
                    || (support.getSourceDropActions() & MOVE) == 0) return false;
            Target target = target((JTree.DropLocation) support.getDropLocation());
            try {
                Object data = support.getTransferable().getTransferData(flavor);
                if (!(data instanceof List<?> list) || !list.stream().allMatch(SidebarItem.class::isInstance)) return false;
                var items = list.stream().map(SidebarItem.class::cast).toList();
                if (!folderHierarchy.canMove(items, target.folder())) return false;
                support.setDropAction(MOVE);
                if (!commit) return true;
                var move = SidebarOrder.insert(target.parent(), target.index(), items);
                if (move == null) return false;
                order = move.order();
                actions.setSetting().accept(orderKey, order.encode());
                if (foldersAlwaysOnTop && move.mixedOrder()) {
                    foldersAlwaysOnTop = false;
                    actions.setSetting().accept("ui.sidebar.foldersFirst", "false");
                }
                setSidebarSort("custom");
                if (!move.reparent().isEmpty()) actions.move().accept(move.reparent(), target.folder());
                return true;
            } catch (java.awt.datatransfer.UnsupportedFlavorException | java.io.IOException error) {
                return false;
            }
        }
    }
}
