package com.jlshell.ui.swing;

import com.jlshell.core.service.AppSettingsService;
import com.jlshell.core.session.SshSession;
import com.jlshell.sftp.model.*;
import com.jlshell.sftp.service.SftpService;
import com.jlshell.sftp.service.TransferProgressListener;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.idea.IdeaComponentPopup;
import com.jlshell.ui.swing.idea.IdeaListPopup;
import com.jlshell.plugin.api.ui.ObservableValue;

import javax.swing.*;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.event.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import java.util.function.Supplier;

/** Native Swing file tool window. All filesystem and SFTP work runs outside the EDT. */
public final class SwingSftpBrowser extends JPanel implements AutoCloseable {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(SwingSftpBrowser.class);
    private static final String SKIP_DROP_CONFIRMATION = "sftp.skipDropConfirmation";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter SHORT_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter PROPERTY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX").withZone(ZoneId.systemDefault());
    private final SshSession session;
    private final SftpService service;
    private final I18nService i18n;
    private final Browser local, remote;
    private final JSplitPane browserSplit;
    private final JPanel bottomToolbar = new BottomToolbar();
    private final JPanel footer = new JPanel(new BorderLayout(8, 0));
    private double verticalRatio = .5, horizontalRatio = .5;
    private final JLabel message = new JLabel(" ");
    private final JLabel transferSpeed = new JLabel();
    private final SftpTransferProgress progress;
    private final String remoteStart;
    private AppSettingsService settings;
    private boolean skipDropConfirmation;
    private boolean preparingTransfer;
    private CompletableFuture<Boolean> transferConfirmation;
    private final JButton cancel;
    private final List<IdeaListPopup> popups = new ArrayList<>();
    private final List<IdeaComponentPopup> directoryPopups = new ArrayList<>();
    private final List<JDialog> previewDialogs = new ArrayList<>();
    private final List<SftpChecksumDialog> checksumDialogs = new ArrayList<>();
    private SftpFilePropertiesDialog propertiesDialog;
    private Runnable unbind = () -> {};
    private com.jlshell.plugin.api.lifecycle.Registration extensionRegistration = com.jlshell.plugin.api.lifecycle.Registration.noop();
    private volatile boolean closed;
    private boolean transferring;
    private String transferSummary;
    String activeTransferDescription() { return !closed && connected && transferring ? transferSummary : null; }
    SftpDownloadLocation activeDownload() { return progress.activeDownload(); }
    private boolean canTransfer() { return !closed && connected && !transferring && !preparingTransfer; }

    private volatile boolean connected = true;
    private volatile boolean cancelled;
    private volatile CompletableFuture<Listing> pendingTransferListing;
    private boolean follow = true;
    private final JToggleButton followButton = new JToggleButton(new WorkbenchIcon(WorkbenchIcon.Kind.FOCUS));
    private String terminalPath;
    private final Supplier<List<Path>> localRoots;

    /** Construct the browser lazily on EDT and subscribe only for its visible lifetime. */
    public static Supplier<SwingSftpBrowser> prepare(SshSession session, SftpService service, I18nService i18n,
                                                    String start, ObservableValue<String> cwd) {
        return prepare(session, service, i18n, start, cwd, null);
    }

    public static Supplier<SwingSftpBrowser> prepare(SshSession session, SftpService service, I18nService i18n,
                                                    String start, ObservableValue<String> cwd, AppSettingsService settings) {
        return () -> {
            SwingSftpBrowser browser = new SwingSftpBrowser(session, service, i18n, start);
            browser.settings = settings;
            var subscription = cwd.subscribe(path -> SwingUtilities.invokeLater(() -> {
                if (!browser.closed) browser.terminalDirectory(path);
            }));
            browser.unbind = subscription::close;
            return browser;
        };
    }

    public SwingSftpBrowser(SshSession session, SftpService service, I18nService i18n, String remoteStart) {
        this(session, service, i18n, remoteStart, Path.of(System.getProperty("user.home")));
    }

    SwingSftpBrowser(SshSession session, SftpService service, I18nService i18n, String remoteStart, Path localStart) {
        this(session, service, i18n, remoteStart, localStart, () -> {
            List<Path> roots = new ArrayList<>();
            FileSystems.getDefault().getRootDirectories().forEach(roots::add);
            return roots;
        });
    }

    SwingSftpBrowser(SshSession session, SftpService service, I18nService i18n, String remoteStart,
                     Path localStart, Supplier<List<Path>> localRoots) {
        super(new BorderLayout());
        this.localRoots = localRoots;
        this.session = session; this.service = service; this.i18n = i18n;
        this.remoteStart = remoteStart == null || remoteStart.isBlank() ? "." : remoteStart;
        progress = new SftpTransferProgress(i18n, SwingSftpBrowser::formatSize, this::failure);
        setOpaque(false);
        setName("sftp.browser"); setMinimumSize(new Dimension(260, 260));
        local = new Browser(false); remote = new Browser(true);
        extensionRegistration = session == null
                ? com.jlshell.plugin.api.lifecycle.Registration.noop()
                : com.jlshell.plugin.loader.HostExtensionRegistry.browser(session.sessionId().toString(),
                new com.jlshell.plugin.loader.HostExtensionRegistry.FileBrowser() {
                    public CompletableFuture<Void> navigate(boolean isRemote,String directory,List<String> selection) {
                        CompletableFuture<Void> result = new CompletableFuture<>();
                        SwingUtilities.invokeLater(() -> {
                            if (closed) { result.completeExceptionally(new IllegalStateException("File browser closed")); return; }
                            Browser browser = isRemote ? remote : local;
                            browser.navigateAndSelect(directory,selection,result);
                        });
                        return result;
                    }
                    public CompletableFuture<Void> preview(com.jlshell.plugin.api.host.HostExtensions.FileRef file) { return openPreview(file); }
                });

        JSplitPane split = new ResizeSplitPane(JSplitPane.VERTICAL_SPLIT, local, remote);
        browserSplit = split;
        split.setOpaque(false);
        split.setName("sftp.verticalSplit"); split.setResizeWeight(.5); split.setDividerSize(5);
        split.setBorder(BorderFactory.createEmptyBorder()); split.setContinuousLayout(true);
        add(split);
        footer.setOpaque(false);
        footer.setName("sftp.footer");
        footer.setBorder(BorderFactory.createCompoundBorder(SwingTheme.border(1, 0, 0, 0), BorderFactory.createEmptyBorder(5, 10, 5, 6)));
        message.setName("sftp.status");
        message.setFont(UIManager.getFont("Label.font").deriveFont(11f));
        message.putClientProperty("JLShell.secondaryForeground", true);
        JPanel activity = new JPanel(new BorderLayout(6, 0)); activity.setOpaque(false);
        transferSpeed.setName("sftp.transferSpeed");
        transferSpeed.setFont(message.getFont());
        transferSpeed.putClientProperty("JLShell.secondaryForeground", true);
        transferSpeed.setVisible(false);
        activity.add(transferSpeed, BorderLayout.WEST);
        cancel = tool(WorkbenchIcon.Kind.CLOSE, t("sftp.cancel"), this::cancelTransfer);
        cancel.setName("sftp.cancel");
        cancel.setVisible(false); activity.add(progress); activity.add(cancel, BorderLayout.EAST);
        footer.add(message); footer.add(activity, BorderLayout.EAST); add(footer, BorderLayout.SOUTH);
        local.navigate(localStart.toString());
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) {
                progress.close();
                dismissPopups();
            }
        });
        remote.navigate(this.remoteStart);
    }

    JComponent bottomToolbar() { return bottomToolbar; }

    private final class BottomToolbar extends JPanel {
        BottomToolbar() {
            super(new FlowLayout(FlowLayout.CENTER, 8, 0));
            setOpaque(false);
        }

        @Override public void doLayout() {
            if (getComponentCount() != 2) {
                super.doLayout();
                return;
            }
            int gap = Math.min(4, getWidth() / 2);
            int available = getWidth() - 2 * gap;
            int localWidth = local.titleRow.getPreferredSize().width;
            int remoteWidth = remote.titleRow.getPreferredSize().width;
            if (localWidth + remoteWidth > available) {
                localWidth = Math.min(localWidth, available / 2);
                remoteWidth = Math.min(remoteWidth, available - localWidth);
            }
            int axis = getWidth() / 2;
            if (remote.getX() > local.getX()) {
                int divider = (local.getX() + local.getWidth() + remote.getX()) / 2;
                axis = SwingUtilities.convertPoint(browserSplit, divider, 0, this).x;
            }
            axis = Math.clamp(axis, localWidth + gap, getWidth() - remoteWidth - gap);
            local.titleRow.setBounds(axis - gap - localWidth, 0, localWidth, getHeight());
            remote.titleRow.setBounds(axis + gap, 0, remoteWidth, getHeight());
        }
    }

    /** Reuse both browser views and in-flight transfers while adapting to the tool's dock. EDT only. */
    void setBottomDocked(boolean bottom) {
        int orientation = bottom ? JSplitPane.HORIZONTAL_SPLIT : JSplitPane.VERTICAL_SPLIT;
        if (browserSplit.getOrientation() == orientation) return;
        int extent = browserSplit.getOrientation() == JSplitPane.VERTICAL_SPLIT
                ? browserSplit.getHeight() : browserSplit.getWidth();
        if (extent > browserSplit.getDividerSize() && browserSplit.getDividerLocation() > 0) {
            double ratio = Math.max(.15, Math.min(.85, browserSplit.getDividerLocation() / (double)(extent - browserSplit.getDividerSize())));
            if (bottom) verticalRatio = ratio; else horizontalRatio = ratio;
        }
        browserSplit.setOrientation(orientation);
        local.setCompactHeader(bottom);
        remote.setCompactHeader(bottom);
        updateFooterVisibility();
        setMinimumSize(bottom ? new Dimension(460, 160) : new Dimension(260, 260));
        revalidate();
        SwingUtilities.invokeLater(() -> {
            if (!closed && browserSplit.getOrientation() == orientation)
                browserSplit.setDividerLocation(bottom ? horizontalRatio : verticalRatio);
        });
    }

    private void cancelTransfer() {
        cancelled = true;
        cancel.setEnabled(false);
        var listing = pendingTransferListing;
        if (listing != null) listing.cancel(false);
    }
    boolean acceptsTerminalUpload() { return canTransfer(); }

    boolean uploadFromTerminal(Transferable drop, String cwd, Runnable onStart) {
        String destination = cwd == null || cwd.isBlank() ? remoteStart : cwd;
        return acceptDrop(remote, drop, destination, onStart);
    }
    private String t(String key) { return i18n.get(key); }
    private void terminalDirectory(String path) {
        if (closed || path == null || path.isBlank()) return;
        terminalPath = path;
        if (follow && !path.equals(remote.requestedPath)) remote.navigate(path);
    }
    private void setFollow(boolean enabled) {
        follow = enabled;
        followButton.setSelected(enabled);
        if (enabled && terminalPath != null && !terminalPath.equals(remote.requestedPath)) remote.navigate(terminalPath);
    }
    private JButton tool(WorkbenchIcon.Kind icon, String title, Runnable action) {
        return tool(new WorkbenchIcon(icon), title, action);
    }
    private JButton tool(Icon icon, String title, Runnable action) {
        JButton button = tool(icon, title);
        button.addActionListener(event -> action.run());
        return button;
    }
    private JButton tool(Icon icon, String title) {
        JButton button = new JButton(icon);
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setPreferredSize(new Dimension(28, 28)); button.setFocusable(false); button.setToolTipText(title);
        button.getAccessibleContext().setAccessibleName(title);
        return button;
    }
    private void status(String text) {
        message.setText(text);
        message.setToolTipText(text);
        updateFooterVisibility();
    }

    private void updateFooterVisibility() {
        footer.setVisible(browserSplit.getOrientation() == JSplitPane.VERTICAL_SPLIT
                || preparingTransfer || transferring || progress.isVisible() || !message.getText().isBlank());
    }
    private void failure(Throwable error) {
        while (error.getCause() != null) error = error.getCause();
        String detail = Objects.toString(error.getMessage(), error.getClass().getSimpleName());
        com.jlshell.plugin.loader.HostExtensionRegistry.error("SFTP",session == null || session.sessionId() == null ? null : session.sessionId().toString(),null,detail);
        status(t("sftp.error") + ": " + detail);
    }
    static boolean validName(String name) {
        return !name.isEmpty() && !name.equals(".") && !name.equals("..")
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf('\0') < 0;
    }
    static String join(String parent, String name) { return parent.endsWith("/") ? parent + name : parent + "/" + name; }
    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
    }
    record Entry(String path, String name, RemoteFileType type, long size, Instant modified,
                 String permissions, Integer uid, Integer gid) {
        boolean directory() { return type == RemoteFileType.DIRECTORY; }
    }
    record Listing(String path, List<Entry> entries) {}
    private CompletableFuture<Listing> readDirectory(boolean remote, String path) {
        if (remote) return CompletableFuture.supplyAsync(() -> service.listDirectory(session, path)).thenCompose(f -> f)
                .thenApply(result -> new Listing(result.canonicalPath(), result.entries().stream()
                        .filter(e -> !e.name().equals(".") && !e.name().equals(".."))
                        .map(e -> new Entry(e.path(), e.name(), e.type(), e.size(), e.modifiedAt(), e.permissionString(), e.uid(), e.gid()))
                        .sorted(order()).toList()));
        return CompletableFuture.supplyAsync(() -> {
            Path dir = Path.of(path).toAbsolutePath().normalize();
            boolean posix = dir.getFileSystem().supportedFileAttributeViews().contains("posix");
            try (var files = Files.list(dir)) {
                return new Listing(dir.toString(), files.map(file -> {
                    try {
                        var attr = readLocalAttributes(file, posix);
                        RemoteFileType type = attr.isDirectory() ? RemoteFileType.DIRECTORY
                                : attr.isRegularFile() ? RemoteFileType.FILE : RemoteFileType.OTHER;
                        String permissions = attr instanceof PosixFileAttributes attributes
                                ? PosixFilePermissions.toString(attributes.permissions()) : "";
                        return new Entry(file.toString(), file.getFileName().toString(), type, attr.size(),
                                attr.lastModifiedTime().toInstant(), permissions, null, null);
                    } catch (Exception ignored) { return null; }
                }).filter(Objects::nonNull).sorted(order()).toList());
            } catch (Exception error) { throw new java.util.concurrent.CompletionException(error); }
        });
    }
    private static BasicFileAttributes readLocalAttributes(Path file, boolean posix) throws java.io.IOException {
        if (posix) {
            try { return Files.readAttributes(file, PosixFileAttributes.class); }
            catch (java.io.IOException | UnsupportedOperationException ignored) {
                // Mounted filesystems may expose only the basic view.
            }
        }
        return Files.readAttributes(file, BasicFileAttributes.class);
    }
    private static Comparator<Entry> order() { return Comparator.comparing(Entry::directory).reversed().thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER); }

    private final class Browser extends JPanel {
        final boolean isRemote;
        final FileModel model = new FileModel();
        final SftpFileTable table = new SftpFileTable(model);
        final JPanel crumbs = new JPanel(new BreadcrumbLayout());
        final JPanel pathHost = new JPanel(new CardLayout()) {
            // The hidden editor must not enlarge the breadcrumb bar.
            @Override public Dimension getPreferredSize() { return crumbs.getPreferredSize(); }

            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                var g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(SwingTheme.color("headerHover"));
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                g.dispose();
            }
        };
        final JTextField editor = new JTextField();
        final JLabel count = new JLabel(" ");
        final JLabel empty = new JLabel(" ", SwingConstants.CENTER);
        final JPanel body = new JPanel(new CardLayout());
        final JPanel header = new JPanel(new BorderLayout());
        final JPanel titleRow = new JPanel(new BorderLayout(8, 0));
        final JPanel pathRow = new JPanel(new BorderLayout(2, 0));
        final JPanel pathActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 1, 0));
        final JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 1, 0));
        final JLabel title;
        final JButton homeButton;
        final JButton upButton;
        final JButton refreshButton;
        private boolean compactHeader;
        String path;
        final JButton transferButton;
        long sequence;
        String requestedPath;
        private AWTEventListener pathDismissListener;
        private javax.swing.Timer breadcrumbClick;
        private final MouseAdapter pathClicks = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                if (isPathDoubleClick(event)) cancelBreadcrumbClick();
            }

            @Override public void mouseClicked(MouseEvent event) {
                if (!(event.getSource() instanceof JButton) && isPathDoubleClick(event)) showPath(true);
            }
        };

        Browser(boolean remoteSide) {
            super(new BorderLayout()); isRemote = remoteSide;
            setName(remoteSide ? "sftp.remote" : "sftp.local"); setMinimumSize(new Dimension(230, 130));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(1, 1, 4, 1));
            body.setOpaque(false);
            header.setOpaque(false);
            titleRow.setName(remoteSide ? "sftp.remote.titleRow" : "sftp.local.titleRow");
            titleRow.setOpaque(false);
            titleRow.setBorder(BorderFactory.createEmptyBorder(4, 10, 0, 6));
            title = new JLabel(t(isRemote ? "sftp.remote" : "sftp.local"),
                    new WorkbenchIcon(isRemote ? WorkbenchIcon.Kind.SERVER : WorkbenchIcon.Kind.COMPUTER), JLabel.LEFT);
            title.setName(getName() + ".title");
            title.setHorizontalTextPosition(SwingConstants.RIGHT);
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            JPanel caption = new JPanel(new FlowLayout(FlowLayout.LEFT, 7, 4));
            caption.setOpaque(false); caption.add(title);
            count.setFont(count.getFont().deriveFont(11f)); count.putClientProperty("JLShell.secondaryForeground", true); caption.add(count);
            titleRow.add(caption);
            actions.setOpaque(false);
            if (isRemote) {
                followButton.setName("sftp.followTerminal"); followButton.setSelected(follow);
                followButton.setToolTipText(t("sftp.followTerminal"));
                followButton.getAccessibleContext().setAccessibleName(t("sftp.followTerminal"));
                followButton.putClientProperty("JButton.buttonType", "toolBarButton");
                followButton.setPreferredSize(new Dimension(28, 28)); followButton.setFocusable(false);
                followButton.addActionListener(event -> setFollow(followButton.isSelected()));
                actions.add(followButton);
            }
            homeButton = tool(new FileActionIcon("home"), t("sftp.goHome"), this::goHome);
            upButton = tool(new FileActionIcon("up"), t("sftp.goUp"), this::up);
            upButton.setName(isRemote ? "sftp.remote.up" : "sftp.local.up");
            refreshButton = tool(WorkbenchIcon.Kind.REFRESH, t("action.refresh"), this::refresh);
            homeButton.setName(getName() + ".home");
            refreshButton.setName(getName() + ".refresh");
            actions.add(homeButton);
            actions.add(upButton);
            actions.add(refreshButton);
            transferButton = tool(new FileActionIcon(isRemote ? "download" : "upload"), t(isRemote ? "sftp.download" : "sftp.upload"), () -> transfer(this, selection()));
            transferButton.setName(isRemote ? "sftp.download" : "sftp.upload");
            transferButton.setEnabled(false); actions.add(transferButton);
            table.getSelectionModel().addListSelectionListener(event -> updateTransferButton());
            addComponentListener(new ComponentAdapter() {
                @Override public void componentResized(ComponentEvent event) {
                    updateHeaderControls();
                    if (compactHeader) bottomToolbar.revalidate();
                }
            });
            JButton more = tool(new WorkbenchIcon(WorkbenchIcon.Kind.MORE), t("sftp.actions"));
            more.addActionListener(event -> menu(more, 0, more.getHeight()));
            actions.add(more);
            titleRow.add(actions, BorderLayout.EAST); header.add(titleRow);
            pathRow.setOpaque(false);
            pathRow.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 5));
            JButton tree = tool(new FileActionIcon("tree"), t("sftp.directoryTree"), () -> showTree(pathRow));
            tree.setName(isRemote ? "sftp.remote.tree" : "sftp.local.tree");
            pathRow.add(tree, BorderLayout.WEST);
            crumbs.setOpaque(false);
            crumbs.addMouseListener(pathClicks);
            pathHost.setOpaque(false); pathHost.add(crumbs, "crumbs"); pathHost.add(editor, "edit");
            editor.setName(isRemote ? "sftp.remote.path" : "sftp.local.path"); IdeaFormStyle.apply(editor);
            editor.addActionListener(event -> { navigate(editor.getText()); showPath(false); });
            editor.addFocusListener(new FocusAdapter() {
                @Override public void focusLost(FocusEvent event) { showPath(false); }
            });
            editor.addHierarchyListener(event -> {
                if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !editor.isShowing())
                    showPath(false);
            });
            editor.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "path.cancel");
            editor.getActionMap().put("path.cancel", new AbstractAction() { public void actionPerformed(ActionEvent e) { showPath(false); } });
            pathRow.add(pathHost);
            pathActions.setOpaque(false);
            pathActions.add(tool(WorkbenchIcon.Kind.EDIT, t("sftp.editPath"), () -> showPath(true)));
            pathRow.add(pathActions, BorderLayout.EAST);
            header.add(pathRow, BorderLayout.SOUTH); add(header, BorderLayout.NORTH);
            table.setName(isRemote ? "sftp.remote.table" : "sftp.local.table");
            DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
                @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focused, int row, int col) {
                    super.getTableCellRendererComponent(t, value, selected, false, row, col);
                    table.styleCell(this, col, false, selected);
                    Entry entry = model.rows.get(t.convertRowIndexToModel(row));
                    setIcon(col == 0 ? SftpFileIcon.of(entry.name, entry.type) : null);
                    if (col == 0 && !entry.directory()) table.fitName(this, entry.name);
                    if (col == 1) setText(entry.directory() ? "—" : formatSize(entry.size));
                    if (col == 2) setText(entry.modified == null ? "—" : (table.fullDate() ? TIME : SHORT_TIME).format(entry.modified));
                    if (col == 3 && (entry.permissions == null || entry.permissions.isBlank())) setText("—");
                    setToolTipText(switch (col) {
                        case 0 -> entry.path;
                        case 2 -> entry.modified == null ? "—" : PROPERTY_TIME.format(entry.modified);
                        default -> getText();
                    });
                    return this;
                }
            };
            renderer.putClientProperty("html.disable", true);
            table.setDefaultRenderer(Object.class, renderer);
            table.setDefaultRenderer(Long.class, renderer);
            table.setDefaultRenderer(Instant.class, renderer);
            if (!isRemote) table.removeColumn(table.getColumnModel().getColumn(3));
            table.addMouseListener(new MouseAdapter() {
                public void mouseClicked(MouseEvent event) {
                    if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)) openSelection();
                }
                public void mousePressed(MouseEvent event) { context(event); }
                public void mouseReleased(MouseEvent event) { context(event); }
                private void context(MouseEvent e) {
                    if (!e.isPopupTrigger()) return;
                    int row = table.rowAtPoint(e.getPoint());
                    if (row >= 0 && !table.isRowSelected(row)) table.setRowSelectionInterval(row, row);
                    menu(table, e.getX(), e.getY());
                }
            });
            bind(KeyEvent.VK_ENTER, 0, "open", this::openSelection);
            bind(KeyEvent.VK_BACK_SPACE, 0, "up", this::up);
            bind(KeyEvent.VK_F5, 0, "refresh", this::refresh);
            bind(KeyEvent.VK_F2, 0, "rename", this::rename);
            bind(KeyEvent.VK_ENTER, InputEvent.ALT_DOWN_MASK, "properties", this::showSelectionProperties);
            bind(KeyEvent.VK_L, java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx(), "path", () -> showPath(true));
            FileTransfer handler = new FileTransfer(this);
            table.setDragEnabled(true); table.setDropMode(DropMode.ON); table.setTransferHandler(handler);
            empty.setTransferHandler(handler);
            body.setTransferHandler(handler);
            JScrollPane scroll = SftpFileTable.scroll(table);
            scroll.setName(getName() + ".scroll");
            empty.setBorder(BorderFactory.createEmptyBorder(20, 8, 20, 8)); empty.putClientProperty("JLShell.secondaryForeground", true);
            body.add(scroll, "files"); body.add(empty, "empty"); add(body);
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            var g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth() - 1, h = getHeight() - 1;
            g.setColor(WorkbenchGlass.tint(SwingTheme.color("formRaised"), WorkbenchGlass.transparency(this) > 0 ? 77 : 52));
            g.fillRoundRect(0, 0, w, h, 16, 16);
            g.setColor(SwingTheme.color("headerHover"));
            g.drawRoundRect(0, 0, w, h, 16, 16);
            if (table.getTableHeader().isShowing()) {
                int y = body.getY() + table.getTableHeader().getHeight();
                g.drawLine(8, y, w - 8, y);
            }
            g.dispose();
        }

        void bind(int key, int modifiers, String name, Runnable action) {
            table.getInputMap().put(KeyStroke.getKeyStroke(key, modifiers), name);
            table.getActionMap().put(name, new AbstractAction() { public void actionPerformed(ActionEvent event) { action.run(); } });
        }
        private boolean isPathDoubleClick(MouseEvent event) {
            return SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 2;
        }

        private void cancelBreadcrumbClick() {
            if (breadcrumbClick == null) return;
            breadcrumbClick.stop();
            breadcrumbClick = null;
        }

        private void activateBreadcrumb(JButton segment, String ancestor) {
            cancelBreadcrumbClick();
            if (!(EventQueue.getCurrentEvent() instanceof MouseEvent mouse) || mouse.getSource() != segment) {
                showTree(segment, ancestor, ancestor);
                return;
            }
            if (isPathDoubleClick(mouse)) {
                navigate(ancestor);
                return;
            }
            if (mouse.getClickCount() != 1) return;
            // Wait for a possible second click before the tree popup takes focus.
            Object interval = Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval");
            breadcrumbClick = new javax.swing.Timer(interval instanceof Integer millis ? millis : 500, event -> {
                breadcrumbClick = null;
                if (segment.isShowing()) showTree(segment, ancestor, ancestor);
            });
            breadcrumbClick.setRepeats(false);
            breadcrumbClick.start();
        }

        void showPath(boolean edit) {
            cancelBreadcrumbClick();
            if (pathDismissListener != null) {
                Toolkit.getDefaultToolkit().removeAWTEventListener(pathDismissListener);
                pathDismissListener = null;
            }
            ((CardLayout) pathHost.getLayout()).show(pathHost, edit ? "edit" : "crumbs");
            editor.setText(path);
            if (edit) {
                pathDismissListener = event -> {
                    if (event instanceof MouseEvent mouse && mouse.getID() == MouseEvent.MOUSE_PRESSED
                            && mouse.getSource() instanceof Component source
                            && source != editor && !SwingUtilities.isDescendingFrom(source, editor))
                        showPath(false);
                };
                Toolkit.getDefaultToolkit().addAWTEventListener(pathDismissListener, AWTEvent.MOUSE_EVENT_MASK);
                editor.requestFocusInWindow();
                editor.selectAll();
            }
        }
        void setCompactHeader(boolean compact) {
            compactHeader = compact;
            if (!isRemote) {
                title.setHorizontalTextPosition(compact ? SwingConstants.LEFT : SwingConstants.RIGHT);
                actions.setComponentOrientation(compact ? ComponentOrientation.RIGHT_TO_LEFT : ComponentOrientation.LEFT_TO_RIGHT);
                titleRow.remove(actions);
                titleRow.add(actions, compact ? BorderLayout.WEST : BorderLayout.EAST);
            }
            if (compact) {
                pathActions.add(upButton, 0);
                bottomToolbar.add(titleRow);
            } else {
                actions.add(upButton, isRemote ? 2 : 1);
                header.add(titleRow, BorderLayout.CENTER);
            }
            titleRow.setBorder(compact ? null : BorderFactory.createEmptyBorder(4, 10, 0, 6));
            updateHeaderControls();
            revalidate();
        }

        private void updateHeaderControls() {
            boolean roomy = getWidth() >= 330;
            count.setVisible(!compactHeader && getWidth() >= 340);
            transferButton.setVisible(!compactHeader || roomy);
        }

        private void goHome() {
            navigate(isRemote ? "." : System.getProperty("user.home"));
        }

        void refresh() {
            if (path != null && Objects.equals(path, requestedPath)) loadDirectory(path, false);
        }
        void up() {
            if (path == null) return;
            String parent = isRemote ? (path.equals("/") ? "/" : path.substring(0, Math.max(1, path.lastIndexOf('/'))))
                    : Optional.ofNullable(Path.of(path).getParent()).orElse(Path.of(path)).toString();
            navigate(parent);
        }
        void navigate(String target) {
            loadDirectory(target, true);
        }
        void loadDirectory(String target, boolean navigating) {
            if (closed || isRemote && !connected || target == null || target.isBlank()) return;
            if (navigating) dismissPopups();
            requestedPath = target;
            long request = ++sequence; count.setText(t("sftp.loading"));
            readDirectory(isRemote, target).whenComplete((listing, error) -> SwingUtilities.invokeLater(() -> {
                if (closed || request != sequence) return;
                if (error != null) { requestedPath = path; count.setText(t("sftp.error")); failure(error); return; }
                boolean pathChanged = !Objects.equals(path, listing.path);
                path = listing.path;
                model.rows = listing.entries;
                model.fireTableDataChanged();
                if (navigating || pathChanged) breadcrumbs();
                count.setText(i18n.get("sftp.itemCount", listing.entries.size()));
                empty.setText(t("sftp.empty")); ((CardLayout) body.getLayout()).show(body, listing.entries.isEmpty() ? "empty" : "files");
            }));
        }
        private boolean transferable(List<Entry> selected) {
            return canTransfer() && selected.stream().anyMatch(e -> e.type == RemoteFileType.FILE || isRemote && e.directory());
        }

        void updateTransferButton() { transferButton.setEnabled(transferable(selection())); }
        List<Entry> selection() { return Arrays.stream(table.getSelectedRows()).map(table::convertRowIndexToModel).mapToObj(model.rows::get).toList(); }
        void openSelection() {
            var selected = selection();
            if (selected.size() != 1) return;
            if (selected.getFirst().directory()) navigate(selected.getFirst().path);
            else openPreview(fileRef(selected.getFirst(),isRemote)).exceptionally(error -> { SwingUtilities.invokeLater(() -> failure(error)); return null; });
        }
        void navigateAndSelect(String target,List<String> selection,CompletableFuture<Void> result) {
            if(closed || isRemote && !connected) { result.completeExceptionally(new IllegalStateException("Browser unavailable")); return; }
            dismissPopups(); requestedPath=target; long request=++sequence;
            readDirectory(isRemote,target).whenComplete((listing,error) -> SwingUtilities.invokeLater(() -> {
                if (error != null) { result.completeExceptionally(error); return; }
                if (closed) { result.completeExceptionally(new IllegalStateException("Browser closed")); return; }
                if(request!=sequence) { result.completeExceptionally(new java.util.concurrent.CancellationException("Navigation superseded")); return; }
                requestedPath=listing.path; path=listing.path; model.rows=listing.entries;
                count.setText(i18n.get("sftp.itemCount",listing.entries.size()));
                model.fireTableDataChanged(); breadcrumbs(); table.clearSelection();
                for(int row=0;row<model.rows.size();row++) if(selection.contains(model.rows.get(row).path)) {
                    int view=table.convertRowIndexToView(row); if(view>=0) table.addRowSelectionInterval(view,view);
                }
                ((CardLayout) body.getLayout()).show(body,listing.entries.isEmpty()?"empty":"files");
                result.complete(null);
            }));
        }

        void breadcrumbs() {
            cancelBreadcrumbClick();
            crumbs.removeAll();
            if (!editor.isVisible()) editor.setText(path);
            crumbs.setToolTipText(path);
            JButton overflow = new JButton("…"); overflow.putClientProperty("JButton.buttonType", "toolBarButton");
            overflow.setToolTipText(t("sftp.ancestors")); overflow.setFocusable(false);

            overflow.addActionListener(event -> {
                List<IdeaListPopup.Row> rows = new ArrayList<>();
                for (String ancestor : ancestors(path, isRemote)) rows.add(menuRow(ancestor, SftpFileIcon.FOLDER, null, true, () -> navigate(ancestor)));
                showMenu(rows, 260, IdeaListPopup.Style.LIST, overflow, 0, overflow.getHeight());
            });
            crumbs.add(overflow);
            for (String ancestor : ancestors(path, isRemote)) {
                String name = isRemote ? (ancestor.equals("/") ? "/" : ancestor.substring(ancestor.lastIndexOf('/') + 1))
                        : Optional.ofNullable(Path.of(ancestor).getFileName()).map(Object::toString).orElse(ancestor);
                JButton segment = new JButton(name); segment.putClientProperty("JButton.buttonType", "toolBarButton");
                segment.putClientProperty("html.disable", true);
                segment.setFont(ancestor.equals(path) ? table.getFont().deriveFont(Font.BOLD) : table.getFont());
                segment.setMargin(new Insets(1, 2, 1, 2)); segment.setFocusable(false); segment.setToolTipText(ancestor);
                segment.addMouseListener(pathClicks); // Cancel the pending popup on the second press, before release.
                segment.addActionListener(event -> activateBreadcrumb(segment, ancestor));
                crumbs.add(segment);
                JLabel separator = new JLabel("›", SwingConstants.CENTER);
                separator.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
                separator.addMouseListener(pathClicks);
                separator.setForeground(SwingTheme.color("secondary")); separator.putClientProperty("JLShell.secondaryForeground", true);
                // The root already displays '/' and the final directory needs no trailing separator.
                separator.putClientProperty("sftp.separator", !name.equals("/") && !ancestor.equals(path));
                crumbs.add(separator);
            }
            crumbs.revalidate(); crumbs.repaint();

        }
        void showTree(Component anchor) {
            if (path == null) return;
            showTree(anchor, isRemote ? "/" : null, path);
        }
        void showTree(Component anchor, String rootPath, String selectedPath) {
            // The local filesystem root breadcrumb also offers every drive, including UNC roots.
            if (!isRemote && rootPath != null && Path.of(rootPath).getParent() == null) rootPath = null;
            String rootLabel = rootPath == null ? t("sftp.localComputer") : rootPath;
            dismissPopups();
            JPanel content = new JPanel(new BorderLayout()); content.setOpaque(false);
            IdeaComponentPopup popup = new IdeaComponentPopup(content); popup.setName("sftp.directoryPopup");
            directoryPopups.add(popup);
            FolderNode root = new FolderNode(rootPath, rootLabel); root.add(new DefaultMutableTreeNode(t("sftp.loading")));
            DefaultTreeModel treeModel = new DefaultTreeModel(root); JTree tree = new JTree(treeModel);
            tree.setOpaque(false);
            tree.putClientProperty("FlatLaf.style", "selectionArc: 8; selectionInsets: 1,2,1,2");
            tree.setToggleClickCount(0);
            tree.setName("sftp.directoryTree"); tree.setRootVisible(true); tree.setShowsRootHandles(true); tree.setRowHeight(Math.max(28, table.getRowHeight()));
            tree.setCellRenderer(new DefaultTreeCellRenderer() {
                public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean focused) {
                    super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, false);
                    setBackgroundNonSelectionColor(null);
                    setIcon(expanded ? SftpFileIcon.OPEN_FOLDER : SftpFileIcon.FOLDER);
                    setIconTextGap(7);
                    setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 8)); return this;
                }
            });
            tree.addTreeWillExpandListener(new TreeWillExpandListener() {
                public void treeWillExpand(TreeExpansionEvent e) { if (e.getPath().getLastPathComponent() instanceof FolderNode node) loadNode(node, treeModel, tree, popup, null); }
                public void treeWillCollapse(TreeExpansionEvent e) {}
            });
            Runnable choose = () -> { if (tree.getLastSelectedPathComponent() instanceof FolderNode node && node.path != null) { popup.close(); navigate(node.path); } };
            tree.addMouseListener(new MouseAdapter() {
                public void mouseReleased(MouseEvent event) {
                    if (!SwingUtilities.isLeftMouseButton(event) || event.getClickCount() != 2) return;
                    TreePath hit = tree.getPathForLocation(event.getX(), event.getY());
                    Rectangle bounds = hit == null ? null : tree.getPathBounds(hit);
                    // Expand controls are outside the renderer bounds. A row click selects that exact path.
                    if (bounds != null && bounds.contains(event.getPoint()) && hit.getLastPathComponent() instanceof FolderNode) {
                        tree.setSelectionPath(hit); choose.run();
                    }
                }
            });
            tree.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "choose");
            tree.getActionMap().put("choose", new AbstractAction() { public void actionPerformed(ActionEvent e) { choose.run(); } });
            JLabel label = new JLabel(rootLabel, new FileActionIcon("tree"), JLabel.LEFT); label.setToolTipText(rootLabel); label.setBorder(BorderFactory.createEmptyBorder(6, 7, 8, 7)); content.add(label, BorderLayout.NORTH);
            JScrollPane scroll = new JScrollPane(tree); scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.setOpaque(false);
            scroll.getViewport().setOpaque(false);
            scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
            scroll.setPreferredSize(new Dimension(Math.max(260, Math.min(420, getWidth() - 20)), Math.max(140, Math.min(330, SwingSftpBrowser.this.getHeight() - 100)))); content.add(scroll);
            popup.show(anchor, 0, anchor.getHeight());
            loadNode(root, treeModel, tree, popup, selectedPath);
            // A previous breadcrumb popup may still be returning focus to its owner on macOS.
            SwingUtilities.invokeLater(() -> {
                if (!tree.isShowing()) return;
                Window owner = SwingUtilities.getWindowAncestor(anchor);
                if (owner != null && owner.isFocused()) tree.requestFocus();
                else tree.requestFocusInWindow();
            });
        }
        void loadNode(FolderNode node, DefaultTreeModel treeModel, JTree tree, IdeaComponentPopup popup, String revealTarget) {
            if (node.loading || node.loaded) return; node.loading = true;
            CompletableFuture<Listing> pending = node.path == null
                    ? CompletableFuture.supplyAsync(() -> {
                        Set<Path> roots = new LinkedHashSet<>(localRoots.get());
                        if (revealTarget != null) roots.add(Path.of(revealTarget).getRoot());
                        List<Entry> entries = roots.stream().filter(Objects::nonNull)
                                .map(root -> new Entry(root.toString(), root.toString(), RemoteFileType.DIRECTORY,
                                        0, Instant.EPOCH, "", null, null))
                                .toList();
                        return new Listing(null, entries);
                    }) : readDirectory(isRemote, node.path);
            pending.whenComplete((listing, error) -> SwingUtilities.invokeLater(() -> {
                if (closed || !popup.isShowing()) return;
                node.loading = false; node.removeAllChildren(); node.loaded = true;
                if (error != null) { node.add(new DefaultMutableTreeNode(t("sftp.error"))); failure(error); }
                else for (Entry entry : listing.entries) if (entry.directory()) {
                    FolderNode child = new FolderNode(entry.path, entry.name); child.add(new DefaultMutableTreeNode(t("sftp.loading"))); node.add(child);
                }
                treeModel.nodeStructureChanged(node); TreePath nodePath = new TreePath(node.getPath()); tree.expandPath(nodePath);
                if (revealTarget != null) {
                    if (Objects.equals(node.path, revealTarget)) { tree.setSelectionPath(nodePath); tree.scrollPathToVisible(nodePath); }
                    else for (int i = 0; i < node.getChildCount(); i++) if (node.getChildAt(i) instanceof FolderNode child && ancestors(revealTarget, isRemote).contains(child.path)) { loadNode(child, treeModel, tree, popup, revealTarget); break; }
                }
            }));
        }
        void menu(Component anchor, int x, int y) {
            var selected = selection();
            List<IdeaListPopup.Row> rows = new ArrayList<>();
            boolean editable = path != null && (!isRemote || connected);
            if (compactHeader) {
                rows.add(menuRow(t("sftp.goHome"), new FileActionIcon("home"), null, !isRemote || connected, this::goHome));
                rows.add(menuRow(t("sftp.goUp"), new FileActionIcon("up"), null, editable, this::up));
                rows.add(menuRow(t("action.refresh"), new WorkbenchIcon(WorkbenchIcon.Kind.REFRESH), null, editable, this::refresh));
            }
            rows.add(menuRow(t(isRemote ? "sftp.download" : "sftp.upload"), new FileActionIcon(isRemote ? "download" : "upload"), null,
                    transferable(selected), () -> transfer(this, selected)));
            if (isRemote) {
                rows.add(menuRow(t("sftp.downloadTo"), new FileActionIcon("download"), null,
                        transferable(selected),
                        () -> chooseDownloadDirectory(selected)));
                rows.add(menuRow(t("sftp.prepareExternalDrag"), null, null,
                        transferable(selected),
                        () -> ((FileTransfer) table.getTransferHandler()).prepareExternalDrag(selected)));
            }
            rows.add(menuRow(t("sftp.newFolder"), new WorkbenchIcon(WorkbenchIcon.Kind.ADD), "", editable, this::mkdir));
            rows.add(menuRow(t("sftp.rename"), new WorkbenchIcon(WorkbenchIcon.Kind.EDIT), null, editable && selected.size() == 1, this::rename));
            rows.add(menuRow(t("sftp.delete"), new WorkbenchIcon(WorkbenchIcon.Kind.DELETE), null, editable && !selected.isEmpty(), this::delete));
            rows.add(menuRow(t("sftp.copyPath"), null, null, path != null,
                    () -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(selected.isEmpty() ? Objects.toString(path, "") : selected.getFirst().path), null)));
            rows.add(menuRow(t("sftp.properties"), new WorkbenchIcon(WorkbenchIcon.Kind.INFO), null, selected.size() == 1, this::showSelectionProperties));
            rows.add(menuRow(t("sftp.md5.calculate"), new FileActionIcon("checksum"), "",
                    (!isRemote || connected) && !transferring && !selected.isEmpty() && selected.stream().noneMatch(Entry::directory),
                    () -> calculateMd5(isRemote, selected)));
            if (isRemote) {
                rows.add(menuRow(t("sftp.followTerminal"), follow ? new WorkbenchIcon(WorkbenchIcon.Kind.CHECK) : null, "", connected, () -> {
                    setFollow(!follow);
                }));
            }
            var context = new com.jlshell.plugin.api.host.HostExtensions.FileSelection(
                    session == null ? null : session.sessionId().toString(),path,selected.stream().map(e -> fileRef(e,isRemote)).toList());
            var pluginRows = new java.util.LinkedHashMap<String, java.util.List<IdeaListPopup.Row>>();
            var pluginNames = new java.util.HashMap<String, String>();
            for(var contribution : com.jlshell.plugin.loader.HostExtensionRegistry.fileContributions(
                    session == null ? null : session.sessionId().toString())) {
                var action = contribution.value();
                try {
                    if (!action.visible().test(context)) continue;
                    var destination = rows;
                    if (action.placement() != com.jlshell.plugin.api.host.HostExtensions.MenuPlacement.TOP_LEVEL) {
                        destination = pluginRows.computeIfAbsent(contribution.pluginId(), key -> new java.util.ArrayList<>());
                        pluginNames.put(contribution.pluginId(), contribution.pluginName());
                    }
                    destination.add(menuRow(action.title(),action.icon(),action.group(),
                            action.enabled().test(context),() -> {
                                try { action.execute().accept(context); }
                                catch(RuntimeException error) { failure(error); }
                            }));
                } catch(RuntimeException error) { com.jlshell.plugin.loader.HostExtensionRegistry.report(error); }
            }
            pluginRows.forEach((id, children) -> rows.add(new IdeaListPopup.Row(pluginNames.get(id), null, null, "", null,
                    children.stream().anyMatch(IdeaListPopup.Row::enabled), children, null)));
            showMenu(rows, 190, IdeaListPopup.Style.CONTEXT, anchor, x, y);
        }

        private void showSelectionProperties() {
            var selected = selection();
            if (closed || selected.size() != 1) return;
            Entry entry = selected.getFirst();
            if (propertiesDialog != null) propertiesDialog.dispose();
            var values = new LinkedHashMap<String, String>();
            values.put("name", entry.name);
            values.put("path", entry.path);
            values.put("type", t(switch (entry.type) {
                case DIRECTORY -> "sftp.type.directory";
                case FILE -> "sftp.type.file";
                case SYMLINK -> "sftp.type.symlink";
                case OTHER -> "sftp.type.other";
            }));
            String size = entry.size < 1024 ? formatSize(entry.size)
                    : i18n.get("sftp.size.exact", formatSize(entry.size), NumberFormat.getIntegerInstance(i18n.getLocale()).format(entry.size));
            values.put("size", entry.directory() ? "—" : size);
            values.put("modified", entry.modified == null ? "—" : PROPERTY_TIME.format(entry.modified));
            if (isRemote || entry.permissions != null && !entry.permissions.isBlank()) {
                values.put("permissions", entry.permissions == null || entry.permissions.isBlank() ? "—" : entry.permissions);
            }
            if (entry.uid != null) values.put("ownerId", Long.toString(Integer.toUnsignedLong(entry.uid)));
            if (entry.gid != null) values.put("groupId", Long.toString(Integer.toUnsignedLong(entry.gid)));
            propertiesDialog = new SftpFilePropertiesDialog(SwingSftpBrowser.this, i18n, isRemote, values,
                    SftpFileIcon.of(entry.name, entry.type));
            propertiesDialog.setVisible(true);
        }

        void mkdir() {
            if (closed || isRemote && !connected) return;
            String name = ask(t("sftp.newFolder"), ""); if (name == null || path == null) return;
            String directory = path;
            mutation(() -> isRemote ? service.createDirectory(session, join(directory, name), false) : CompletableFuture.runAsync(() -> {
                try { Files.createDirectory(Path.of(directory).resolve(name)); } catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
            }));
        }
        void rename() {
            if (closed || isRemote && !connected) return;
            var selected = selection(); if (selected.size() != 1) return; Entry entry = selected.getFirst();
            String name = ask(t("sftp.rename"), entry.name); if (name == null || name.equals(entry.name)) return;
            String directory = path;
            mutation(() -> isRemote ? service.rename(session, entry.path, join(directory, name)) : CompletableFuture.runAsync(() -> {
                try { Files.move(Path.of(entry.path), Path.of(directory).resolve(name)); } catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
            }));
        }
        String ask(String title, String initial) {
            String value = SwingFormDialog.showAndWait(title, "sftp.name.dialog", i18n, () -> {
                var field = new JTextField(initial);
                field.setName("sftp.name");
                field.getAccessibleContext().setAccessibleName(title);
                field.selectAll();
                var body = new JPanel(new BorderLayout());
                body.setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));
                body.add(field);
                return new SwingFormDialog.Form<>(body, field::getText, title);
            }, 480, 0);
            if (closed || isRemote && !connected || value == null || value.isBlank()) return null;
            value = value.trim();
            if (!validName(value)) { status(t("sftp.invalidName")); return null; }
            return value;
        }
        void delete() {
            if (closed || isRemote && !connected) return;
            var selected = selection(); if (selected.isEmpty()) return;
            String confirmation = selected.size() == 1 ? i18n.get("sftp.delete.confirm", selected.getFirst().name) : i18n.get("sftp.delete.confirmMulti", selected.size());
            boolean accepted = SwingFormDialog.await(SwingMessages.confirmNamed(t("sftp.delete"), "sftp.delete.dialog",
                    confirmation, t("sftp.delete"), i18n));
            if (!accepted || closed || isRemote && !connected) return;
            mutation(() -> {
                CompletableFuture<Void> result = CompletableFuture.completedFuture(null);
                for (Entry entry : selected) result = result.thenCompose(v -> isRemote ? service.delete(session, entry.path, entry.directory()) : CompletableFuture.runAsync(() -> {
                    try {
                        Files.walkFileTree(Path.of(entry.path), new SimpleFileVisitor<>() {
                            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws java.io.IOException { Files.delete(file); return FileVisitResult.CONTINUE; }
                            public FileVisitResult postVisitDirectory(Path dir, java.io.IOException error) throws java.io.IOException { if (error != null) throw error; Files.delete(dir); return FileVisitResult.CONTINUE; }
                        });
                    } catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
                }));
                return result;
            });
        }
        void mutation(Supplier<CompletableFuture<Void>> operation) {
            count.setText(t("sftp.loading"));
            CompletableFuture.supplyAsync(operation).thenCompose(f -> f).whenComplete((v, error) -> SwingUtilities.invokeLater(() -> {
                if (closed) return; if (error != null) failure(error); refresh();
            }));
        }
    }
    private static List<String> ancestors(String path, boolean remote) {
        if (!remote) {
            List<String> result = new ArrayList<>(); Path current = Path.of(path).toAbsolutePath().normalize();
            while (current != null) { result.addFirst(current.toString()); current = current.getParent(); } return result;
        }
        List<String> result = new ArrayList<>(); result.add("/"); String current = "";
        for (String part : path.split("/")) if (!part.isEmpty()) { current += "/" + part; result.add(current); } return result;
    }
    /** Keep current folders visible. Earlier ancestors remain reachable through the leading menu. */
    private static final class BreadcrumbLayout implements LayoutManager {
        public void addLayoutComponent(String name, Component component) {}
        public void removeLayoutComponent(Component component) {}
        private static final int OVERFLOW_WIDTH = 27;
        private int height(Container parent) {
            return Math.max(28, parent.getFontMetrics(parent.getFont()).getHeight() + 8);
        }
        public Dimension minimumLayoutSize(Container parent) { return new Dimension(40, height(parent)); }
        public Dimension preferredLayoutSize(Container parent) { return new Dimension(160, height(parent)); }
        private static int separatorWidth(Component component) {
            return Boolean.TRUE.equals(((JComponent) component).getClientProperty("sftp.separator"))
                    ? component.getPreferredSize().width : 0;
        }
        public void layoutContainer(Container parent) {
            int count = parent.getComponentCount(); if (count == 0) return;
            int width = parent.getWidth(), height = parent.getHeight(), used = 0, first = count - 2;
            int maxSegment = Math.max(40, width - OVERFLOW_WIDTH);
            for (int i = count - 2; i >= 1; i -= 2) {
                int pair = Math.min(maxSegment, parent.getComponent(i).getPreferredSize().width) + separatorWidth(parent.getComponent(i + 1));
                if (i < count - 2 && used + pair + (i > 1 ? OVERFLOW_WIDTH : 0) > width) break;
                used += pair; first = i;
            }
            boolean overflow = first > 1; int x = overflow ? OVERFLOW_WIDTH : 0;
            Component menu = parent.getComponent(0); menu.setVisible(overflow); menu.setBounds(0, 0, OVERFLOW_WIDTH, height);
            for (int i = 1; i < count; i += 2) {
                Component segment = parent.getComponent(i), separator = parent.getComponent(i + 1);
                boolean visible = i >= first; segment.setVisible(visible); separator.setVisible(visible && separatorWidth(separator) > 0);
                if (visible) {
                    int separatorWidth = separatorWidth(separator);
                    int segmentWidth = Math.min(Math.min(maxSegment, segment.getPreferredSize().width), Math.max(12, width - x - separatorWidth));
                    segment.setBounds(x, 0, segmentWidth, height); x += segmentWidth;
                    separator.setBounds(x, 0, separatorWidth, height); x += separatorWidth;
                }
            }
        }
    }
    private static final class FolderNode extends DefaultMutableTreeNode {
        final String path; boolean loading, loaded;
        FolderNode(String path, String name) { super(name); this.path = path; }
    }
    private final class FileModel extends AbstractTableModel {
        List<Entry> rows = List.of();
        public int getRowCount() { return rows.size(); }
        public int getColumnCount() { return 4; }
        public String getColumnName(int column) { return t(switch (column) { case 0 -> "sftp.name"; case 1 -> "sftp.size"; case 2 -> "sftp.modified"; default -> "sftp.permissions"; }); }
        public Class<?> getColumnClass(int column) { return switch (column) { case 1 -> Long.class; case 2 -> Instant.class; default -> String.class; }; }
        public Object getValueAt(int row, int column) {
            Entry entry = rows.get(row);
            return switch (column) { case 0 -> entry.name; case 1 -> entry.directory() ? null : entry.size; case 2 -> entry.modified; default -> entry.permissions; };
        }
    }
    private IdeaListPopup.Row menuRow(String title, Icon icon, String group, boolean enabled, Runnable action) {
        return new IdeaListPopup.Row(title, null, icon, null, group, enabled, List.of(), action);
    }
    private void showMenu(List<IdeaListPopup.Row> rows, int width, IdeaListPopup.Style style, Component anchor, int x, int y) {
        dismissPopups();
        IdeaListPopup popup = new IdeaListPopup(rows, width, false, "", style);
        popups.add(popup); popup.show(anchor, x, y);
    }
    private void transfer(Browser from, List<Entry> entries) {
        Browser target = from.isRemote ? local : remote;
        transferTo(target, target.path, entries);
    }

    private void chooseDownloadDirectory(List<Entry> entries) {
        if (!canTransfer()) return;
        SwingSettingsFileChooser.openAsync(t("sftp.downloadTo"), true, null).whenComplete((directory, error) -> {
            if (closed || !connected) return;
            if (error != null) failure(error);
            else if (directory != null) transferTo(local, directory.getAbsolutePath(), entries);
        });
    }

    private void transferTo(Browser target, String path, List<Entry> entries) {
        if (!canTransfer() || path == null) return;
        List<Entry> files = target.isRemote ? entries.stream().filter(entry -> entry.type == RemoteFileType.FILE).toList() : entries;
        if (!files.isEmpty()) prepareTransfer(target, path, CompletableFuture.completedFuture(files), false, () -> {});
    }

    private record PreparedTransfer(List<Entry> files, String destination, boolean overwrite,
                                    boolean skipConfirmation, SftpDownloadPlan download) {
        int skipped() { return download == null ? 0 : download.skipped(); }
    }

    private Listing readForTransfer(String path) {
        // Stop waiting for a slow directory without cancelling unrelated navigation or closing SSH.
        var listing = readDirectory(true, path);
        pendingTransferListing = listing;
        try {
            if (cancelled || closed || !connected) listing.cancel(false);
            return listing.join();
        } finally {
            pendingTransferListing = null;
        }
    }

    private SftpDownloadPlan scanDownload(Path destination, List<Entry> entries) throws IOException {
        return SftpDownloadPlan.scan(destination, entries, this::readForTransfer,
                () -> closed || !connected || cancelled, i18n);
    }

    private void beginPreparation(String text) {
        preparingTransfer = true;
        cancelled = false;
        cancel.setEnabled(true);
        cancel.setVisible(true);
        updateTransferButtons();
        status(text);
    }

    private void prepareTransfer(Browser target, String path, CompletableFuture<List<Entry>> sources,
                                 boolean dropped, Runnable onStart) {
        beginPreparation(t("sftp.progress.preparing"));
        sources.thenApplyAsync(files -> {
            if (files.isEmpty()) return null;
            boolean skip = dropped && settings != null
                    && Boolean.parseBoolean(settings.get(SKIP_DROP_CONFIRMATION, "false"));
            if (!target.isRemote) {
                try {
                    Path directory = Path.of(path).toAbsolutePath().normalize();
                    var plan = scanDownload(directory, files);
                    return new PreparedTransfer(plan.entries(), directory.toString(), plan.overwrite(), skip, plan);
                } catch (IOException error) { throw new CompletionException(error); }
            }
            Set<String> names = new HashSet<>();
            for (Entry file : files) {
                if (!validName(file.name) || !names.add(file.name)) {
                    throw new IllegalArgumentException(t("sftp.progress.invalidFiles"));
                }
            }
            Listing listing = readForTransfer(path);
            return new PreparedTransfer(files, listing.path, remoteOverwrite(names, listing), skip, null);
        }, Thread::startVirtualThread).whenComplete((prepared, error) -> SwingUtilities.invokeLater(() -> {
            if (closed || !connected) return;
            cancel.setVisible(false);
            if (cancelled || error != null || prepared == null || prepared.files.isEmpty()) {
                finishPreparation();
                if (cancelled) status(t("sftp.cancelled"));
                else if (error != null) failure(error);
                else if (prepared != null && prepared.skipped() > 0) status(i18n.get("sftp.downloadSkipped", prepared.skipped()));
                else status(t("sftp.progress.invalidFiles"));
                return;
            }
            boolean ask = dropped && !skipDropConfirmation && !prepared.skipConfirmation;
            if (!ask && !prepared.overwrite) {
                confirmTransfer(target, prepared, onStart, false);
                return;
            }
            transferConfirmation = confirmation(target, prepared, ask);
            transferConfirmation.whenComplete((skip, dialogError) -> {
                transferConfirmation = null;
                if (closed || !connected) return;
                if (dialogError != null || skip == null) {
                    finishPreparation();
                    if (dialogError != null) failure(dialogError);
                    else status("");
                    return;
                }
                confirmTransfer(target, prepared, onStart, skip);
            });
        }));
    }

    private boolean remoteOverwrite(Set<String> names, Listing listing) {
        boolean overwrite = false;
        for (Entry existing : listing.entries) {
            if (!names.contains(existing.name)) continue;
            if (existing.directory()) throw new IllegalArgumentException(t("sftp.progress.invalidFiles"));
            overwrite = true;
        }
        return overwrite;
    }

    private CompletableFuture<Boolean> confirmation(Browser target, PreparedTransfer prepared, boolean allowSkip) {
        String action = t(target.isRemote ? "sftp.upload" : "sftp.download");
        return SwingFormDialog.showAsync(action, "sftp.dropConfirmation", i18n, () -> {
            JPanel content = new JPanel(new BorderLayout(0, 8));
            content.setBorder(BorderFactory.createEmptyBorder(16, 20, 12, 20));
            JPanel overview = new JPanel(new BorderLayout(0, 6));
            String label = prepared.files.stream().anyMatch(Entry::directory) ? "sftp.progress.confirmItems" : "sftp.progress.confirm";
            overview.add(new JLabel(i18n.get(label, action, prepared.files.size())), BorderLayout.NORTH);
            JTextField path = new JTextField(prepared.destination);
            path.setName("sftp.dropDestination");
            path.setEditable(false);
            path.setToolTipText(prepared.destination);
            overview.add(path);
            content.add(overview, BorderLayout.NORTH);
            JList<String> names = new JList<>(prepared.files.stream().map(Entry::name).toArray(String[]::new));
            names.setFixedCellHeight(Math.max(28, names.getFontMetrics(names.getFont()).getHeight() + 9));
            names.putClientProperty("FlatLaf.style", "selectionArc: 10; selectionInsets: 1,4,1,4");
            names.setCellRenderer(new DefaultListCellRenderer() {
                { putClientProperty("html.disable", true); }
                @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                    super.getListCellRendererComponent(list, value, index, selected, focus);
                    setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
                    setIcon(SftpFileIcon.of(getText(), prepared.files.get(index).type));
                    setIconTextGap(7);
                    return this;
                }
            });
            content.add(new JScrollPane(names));
            JPanel options = new JPanel(new GridLayout(0, 1, 0, 5));
            if (prepared.skipped() > 0) options.add(new JLabel(i18n.get("sftp.downloadSkipped", prepared.skipped())));
            if (prepared.overwrite) options.add(new JLabel(t("sftp.overwrite")));
            JCheckBox skip = new JCheckBox(t("sftp.progress.skipConfirm"));
            skip.setName("sftp.skipDropConfirmation");
            if (allowSkip) options.add(skip);
            content.add(options, BorderLayout.SOUTH);
            return new SwingFormDialog.Form<>(content, skip::isSelected, action);
        }, 510, 305);
    }

    private void finishPreparation() {
        preparingTransfer = false;
        updateTransferButtons();
    }

    private void updateTransferButtons() {
        local.updateTransferButton();
        remote.updateTransferButton();
    }

    private void confirmTransfer(Browser target, PreparedTransfer prepared, Runnable onStart, boolean skip) {
        preparingTransfer = false;
        if (skip) {
            skipDropConfirmation = true;
            if (settings != null) CompletableFuture.runAsync(() -> settings.set(SKIP_DROP_CONFIRMATION, "true"))
                    .exceptionally(error -> {
                        LOG.warn("Cannot save file drop preference", error);
                        return null;
                    });
        }
        startTransfer(target, prepared);
        onStart.run();
    }

    private void startTransfer(Browser target, PreparedTransfer prepared) {
        List<Entry> files = prepared.files;
        String targetPath = prepared.destination;
        boolean upload = target.isRemote;
        String action = t(upload ? "sftp.upload" : "sftp.download");
        String activityFiles = files.size() == 1 ? files.getFirst().name : files.getFirst().name + " … (" + files.size() + ")";
        var notificationTarget = session == null ? null :
                new com.jlshell.core.support.RecentApplicationLogs.Transfer(session.sessionId().toString());
        com.jlshell.core.support.RecentApplicationLogs.shared().append(Instant.now(), "INFO", "Transfer",
                t("statusbar.transferStarted") + " · " + activityFiles, notificationTarget);
        transferring = true;
        cancelled = false;
        updateTransferButtons();
        Path localDestination = upload ? null : Path.of(targetPath);
        progress.begin(files.stream().map(file -> new SftpTransferProgress.File(file.name, file.size,
                upload ? null : localDestination.resolve(file.name))).toList(), files.stream().anyMatch(Entry::directory));
        transferSpeed.setVisible(true);
        showTransferSummary(action);
        cancel.setEnabled(true);
        cancel.setVisible(true);

        CompletableFuture<Void> chain = CompletableFuture.runAsync(() -> {
            for (int index = 0; index < files.size(); index++) {
                Entry file = files.get(index);
                int row = index;
                if (cancelled || closed) throw new java.util.concurrent.CancellationException();
                SwingUtilities.invokeLater(() -> {
                    if (!closed) {
                        progress.update(row, 0, file.size, 0);
                        showTransferSummary(action);
                    }
                });
                TransferProgressListener listener = transferListener(row, action);
                if (upload) {
                    var request = new TransferRequest(Path.of(file.path), join(targetPath, file.name),
                            TransferResumeMode.OVERWRITE, 64 * 1024);
                    service.upload(session, request, listener).join();
                } else {
                    try { prepared.download.download(file, service, session, listener); }
                    catch (IOException error) { throw new CompletionException(error); }
                }
                SwingUtilities.invokeLater(() -> {
                    progress.complete(row);
                    if (!closed) showTransferSummary(action);
                });
            }
        }, Thread::startVirtualThread);
        chain.whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
            boolean stopped = error != null && cancelled;
            com.jlshell.core.support.RecentApplicationLogs.shared().append(Instant.now(), stopped ? "INFO" : error != null ? "ERROR" : "SUCCESS", "Transfer",
                    (stopped ? t("sftp.cancelled") : error != null ? t("statusbar.transferFailed") : t("status.transferCompleted")) + " · " + activityFiles, notificationTarget);
            if (closed) return;
            transferring = false;
            transferSummary = null;
            updateTransferButtons();
            progress.finish(stopped);
            transferSpeed.setVisible(false);
            cancel.setVisible(false);
            if (!connected) status(t("sftp.disconnected"));
            else if (stopped) status(t("sftp.cancelled"));
            else if (error != null) failure(error);
            else if (prepared.skipped() > 0) status(t("status.transferCompleted") + " · " + i18n.get("sftp.downloadSkipped", prepared.skipped()));
            else status(t("status.transferCompleted"));
            if (connected && targetPath.equals(target.path)) target.refresh();
        }));
    }

    private TransferProgressListener transferListener(int row, String action) {
        return new TransferProgressListener() {
            private long sampledAt = System.nanoTime();
            private long sampledBytes;
            private long speed;

            @Override public boolean isCancelled() { return cancelled || closed; }

            @Override public void onStarted(TransferProgress p) {
                sampledAt = System.nanoTime();
                sampledBytes = p.transferredBytes();
                display(p);
            }

            @Override public void onCompleted(TransferProgress p) { display(p); }

            @Override public void onProgress(TransferProgress p) {
                long now = System.nanoTime();
                long elapsed = now - sampledAt;
                if (elapsed >= 200_000_000L) {
                    long rate = Math.round((p.transferredBytes() - sampledBytes) * 1_000_000_000d / elapsed);
                    speed = speed == 0 ? rate : Math.round(speed * .65 + rate * .35);
                    sampledAt = now;
                    sampledBytes = p.transferredBytes();
                } else if (p.transferredBytes() < p.totalBytes()) {
                    return;
                }
                display(p);
            }

            private void display(TransferProgress p) {
                long rate = speed;
                SwingUtilities.invokeLater(() -> {
                    if (!closed && connected) {
                        progress.update(row, p.transferredBytes(), p.totalBytes(), rate);
                        showTransferSummary(action);
                    }
                });
            }
        };
    }

    private void showTransferSummary(String action) {
        String batch = progress.summary(action);
        String rate = progress.rate();
        transferSummary = batch + " · " + rate;
        transferSpeed.setText(rate);
        status(batch);
    }

    private void calculateMd5(boolean isRemote, List<Entry> entries) {
        if (closed || isRemote && !connected || entries.isEmpty()) return;
        var files = entries.stream().filter(entry -> !entry.directory())
                .map(entry -> new SftpChecksumDialog.File(entry.name, entry.path)).toList();
        checksumDialogs.removeIf(dialog -> !dialog.isDisplayable());
        checksumDialogs.add(new SftpChecksumDialog(this, files, i18n, (file, stopped) -> {
            java.util.function.BooleanSupplier cancelled = () -> stopped.getAsBoolean() || closed || isRemote && !connected;
            if (isRemote) return service.md5(session, file.path(), cancelled);
            return CompletableFuture.supplyAsync(() -> {
                try { return com.jlshell.sftp.service.FileChecksums.localMd5(Path.of(file.path()), cancelled); }
                catch (java.io.IOException error) { throw new java.util.concurrent.CompletionException(error); }
            });
        }));
    }
    private record DragSelection(Browser source, List<Entry> files) {}
    private static final DataFlavor INTERNAL = new DataFlavor(DataFlavor.javaJVMLocalObjectMimeType
            + ";class=" + DragSelection.class.getName(), "JLShell files");

    static boolean supportsUpload(TransferHandler.TransferSupport support) {
        return support.isDrop() && (support.isDataFlavorSupported(INTERNAL)
                || support.isDataFlavorSupported(DataFlavor.javaFileListFlavor));
    }

    private boolean acceptDrop(Browser target, Transferable drop, String destination, Runnable onStart) {
        if (!canTransfer() || destination == null) return false;
        try {
            CompletableFuture<List<Entry>> files;
            if (drop.isDataFlavorSupported(INTERNAL)) {
                DragSelection data = (DragSelection) drop.getTransferData(INTERNAL);
                if (data.source != (target.isRemote ? local : remote) || data.files.isEmpty()) return false;
                files = CompletableFuture.completedFuture(data.files);
            } else if (target.isRemote && drop.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                @SuppressWarnings("unchecked") var paths = (List<java.io.File>) drop.getTransferData(DataFlavor.javaFileListFlavor);
                if (paths.isEmpty()) return false;
                files = CompletableFuture.supplyAsync(() -> readDroppedFiles(paths));
            } else {
                return false;
            }
            prepareTransfer(target, destination, files, true, onStart);
            return true;
        } catch (UnsupportedFlavorException | java.io.IOException error) {
            failure(error);
            return false;
        }
    }

    private List<Entry> readDroppedFiles(List<java.io.File> files) {
        List<Entry> entries = new ArrayList<>();
        for (java.io.File file : files) {
            Path path = file.toPath();
            try {
                BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
                if (!attrs.isRegularFile()) throw new IllegalArgumentException(t("sftp.progress.invalidFiles"));
                entries.add(new Entry(path.toString(), file.getName(), RemoteFileType.FILE,
                        attrs.size(), null, "", null, null));
            } catch (java.io.IOException error) {
                throw new java.util.concurrent.CompletionException(error);
            }
        }
        return entries;
    }

    private static final DataFlavor URI_LIST = new DataFlavor("text/uri-list;class=java.lang.String", "URI list");

    private record FileDrag(DragSelection selection, List<File> files, boolean prepareOnCancel) implements Transferable {
        @Override public DataFlavor[] getTransferDataFlavors() {
            if (files.isEmpty()) return new DataFlavor[]{INTERNAL};
            return new DataFlavor[]{INTERNAL, DataFlavor.javaFileListFlavor, URI_LIST};
        }

        @Override public boolean isDataFlavorSupported(DataFlavor flavor) {
            return INTERNAL.equals(flavor) || !files.isEmpty()
                    && (DataFlavor.javaFileListFlavor.equals(flavor) || URI_LIST.equals(flavor));
        }

        @Override public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
            if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
            if (INTERNAL.equals(flavor)) return selection;
            if (DataFlavor.javaFileListFlavor.equals(flavor)) return files;
            return files.stream().map(file -> file.toURI().toASCIIString()).collect(Collectors.joining("\r\n", "", "\r\n"));
        }
    }

    private record ExternalFiles(List<Entry> selection, List<File> files, int skipped) {}

    final class FileTransfer extends TransferHandler {
        private final Browser browser;
        private ExternalFiles prepared;
        private boolean startingDrag;
        FileTransfer(Browser browser) { this.browser = browser; }
        @Override public int getSourceActions(JComponent component) { return COPY; }
        @Override public void exportAsDrag(JComponent component, InputEvent event, int action) {
            startingDrag = true;
            try {
                super.exportAsDrag(component, event, action);
            } finally {
                startingDrag = false;
            }
        }

        @Override protected Transferable createTransferable(JComponent component) {
            List<Entry> files = browser.selection();
            if (files.isEmpty()) return null;
            if (browser.isRemote ? files.stream().noneMatch(file -> file.type == RemoteFileType.FILE || file.directory())
                    : files.stream().anyMatch(file -> file.type != RemoteFileType.FILE)) return null;
            List<File> nativeFiles;
            if (browser.isRemote) {
                nativeFiles = prepared != null && prepared.selection().equals(files) ? prepared.files() : List.of();
            } else {
                nativeFiles = files.stream().map(file -> Path.of(file.path).toFile()).toList();
            }
            if (nativeFiles.isEmpty() && browser.isRemote && !connected) return null;
            if (!nativeFiles.isEmpty() && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux")) {
                ((SystemFlavorMap) SystemFlavorMap.getDefaultFlavorMap()).addUnencodedNativeForFlavor(URI_LIST, "text/uri-list");
            }
            // Cancelling an internal directory drag must not download an entire tree implicitly.
            return new FileDrag(new DragSelection(browser, files), nativeFiles,
                    startingDrag && nativeFiles.isEmpty() && files.stream().noneMatch(Entry::directory));
        }

        @Override protected void exportDone(JComponent source, Transferable data, int action) {
            if (action == NONE && data instanceof FileDrag drag && drag.prepareOnCancel()) {
                prepareExternalDrag(drag.selection().files());
            }
        }

        private void prepareExternalDrag(List<Entry> entries) {
            if (!canTransfer()) return;
            if (prepared != null && prepared.selection().equals(entries)) {
                status(t("sftp.externalDragReady"));
                return;
            }
            beginPreparation(t("sftp.externalDragPreparing"));
            Thread.startVirtualThread(() -> {
                try {
                    var files = stageExternalFiles(entries);
                    SwingUtilities.invokeLater(() -> finishExternalPreparation(files, null));
                } catch (RuntimeException error) {
                    SwingUtilities.invokeLater(() -> finishExternalPreparation(null, error));
                }
            });
        }

        private void finishExternalPreparation(ExternalFiles files, Throwable error) {
            if (closed || !connected) return;
            cancel.setVisible(false);
            finishPreparation();
            if (cancelled) status(t("sftp.cancelled"));
            else if (error != null) failure(error);
            else {
                prepared = files;
                status(t("sftp.externalDragReady") + (files.skipped == 0 ? "" : " · " + i18n.get("sftp.downloadSkipped", files.skipped)));
            }
        }

        private ExternalFiles stageExternalFiles(List<Entry> entries) {
            Path directory = null;
            List<Path> paths = new ArrayList<>();
            boolean finished = false;
            try {
                directory = Files.createTempDirectory("jlshell-sftp-drag-");
                // Keep files available until exit. A file manager can copy them after the drop event ends.
                directory.toFile().deleteOnExit();
                var plan = scanDownload(directory, entries);
                var roots = new ArrayList<File>();
                var listener = new TransferProgressListener() {
                    @Override public boolean isCancelled() { return closed || !connected || cancelled; }
                };
                for (Entry entry : plan.entries()) {
                    Path target = directory.resolve(entry.name);
                    plan.download(entry, service, session, listener);
                    paths.add(target);
                    target.toFile().deleteOnExit();
                    if (directory.equals(target.getParent())) roots.add(target.toFile());
                }
                finished = true;
                return new ExternalFiles(entries, roots, plan.skipped());
            } catch (IOException error) {
                throw new CompletionException(error);
            } finally {
                if (!finished) {
                    paths.reversed().forEach(this::deleteIncomplete);
                    if (directory != null) deleteIncomplete(directory);
                }
            }
        }

        private void deleteIncomplete(Path path) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException error) {
                LOG.debug("Could not delete temporary drag file", error);
            }
        }

        @Override public boolean canImport(TransferSupport support) {
            if (!canTransfer() || browser.path == null || !support.isDrop()) return false;
            boolean accepted = support.isDataFlavorSupported(INTERNAL)
                    || browser.isRemote && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            if (!accepted || (support.getSourceDropActions() & COPY) == 0) return false;
            support.setDropAction(COPY);
            return true;
        }
        @Override public boolean importData(TransferSupport support) {
            if (!canImport(support)) return false;
            var location = support.getDropLocation();
            return drop(support.getTransferable(), location instanceof JTable.DropLocation tableDrop ? tableDrop : null);
        }

        boolean drop(Transferable files, JTable.DropLocation location) {
            String destination = browser.path;
            if (location != null && location.getRow() >= 0) {
                Entry entry = browser.model.rows.get(browser.table.convertRowIndexToModel(location.getRow()));
                if (entry.directory()) destination = entry.path;
            }
            return acceptDrop(browser, files, destination, () -> {});
        }
    }
    private com.jlshell.plugin.api.host.HostExtensions.FileRef fileRef(Entry entry,boolean isRemote) {
        return new com.jlshell.plugin.api.host.HostExtensions.FileRef(isRemote ? session.sessionId().toString() : null,
                entry.path,entry.name,entry.directory(),entry.size);
    }
    private CompletableFuture<Void> openPreview(com.jlshell.plugin.api.host.HostExtensions.FileRef file) {
        CompletableFuture<JComponent> content = null;
        for(var provider : com.jlshell.plugin.loader.HostExtensionRegistry.previews(
                session == null ? null : session.sessionId().toString())) {
            try {
                if(provider.accepts().test(file)) {
                    content=com.jlshell.terminal.support.SwingExecutors.supplyOnEdtAsync(() -> provider.create().apply(file)).thenCompose(java.util.function.Function.identity());
                    break;
                }
            } catch(RuntimeException error) { return CompletableFuture.failedFuture(error); }
        }
        if(content==null) {
            CompletableFuture<byte[]> bytes = file.remote() ? service.readRange(session,file.path(),0,256*1024)
                    : CompletableFuture.supplyAsync(() -> {
                        try(var input=Files.newInputStream(Path.of(file.path()))) { return input.readNBytes(256*1024); }
                        catch(java.io.IOException error) { throw new java.util.concurrent.CompletionException(error); }
                    });
            content=bytes.thenCompose(value -> com.jlshell.terminal.support.SwingExecutors.supplyOnEdtAsync(() -> {
                JTextArea text=new JTextArea(new String(value,java.nio.charset.StandardCharsets.UTF_8)); text.setEditable(false);
                text.setCaretPosition(0); return new JScrollPane(text);
            }));
        }
        return content.thenCompose(component -> com.jlshell.terminal.support.SwingExecutors.runOnEdtAsync(() -> {
            if(closed) { if(component instanceof AutoCloseable resource) { try { resource.close(); } catch(Exception error) { failure(error); } } return; }
            JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(this),file.name());
            previewDialogs.add(dialog);
            dialog.setName("sftp.preview");
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            dialog.add(component, BorderLayout.CENTER);
            SwingDialogChrome.configurePreview(dialog);
            dialog.getRootPane().registerKeyboardAction(event -> dialog.dispatchEvent(new WindowEvent(dialog, WindowEvent.WINDOW_CLOSING)),
                    KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
            dialog.setSize(800,560); dialog.setLocationRelativeTo(this);
            dialog.addWindowListener(new WindowAdapter() { public void windowClosed(WindowEvent event) {
                previewDialogs.remove(dialog);
                if(component instanceof AutoCloseable resource) try { resource.close(); } catch(Exception error) { failure(error); }
            }});
            dialog.setVisible(true);
        }));
    }

    private void dismissPopups() {
        local.showPath(false);
        remote.showPath(false);
        popups.forEach(popup -> popup.setVisible(false)); popups.clear();
        directoryPopups.forEach(IdeaComponentPopup::close); directoryPopups.clear();
    }
    public void disconnected() {
        connected = false; cancelTransfer(); preparingTransfer = false; followButton.setEnabled(false);
        cancel.setVisible(false);
        progress.close();
        if (transferConfirmation != null) transferConfirmation.cancel(false);
        local.updateTransferButton(); remote.updateTransferButton();
        remote.sequence++; remote.count.setText(t("sftp.disconnected")); status(t("sftp.disconnected"));
        dismissPopups();
    }
    public void close() {
        if (closed) return;
        closed = true;
        progress.close();
        if (transferConfirmation != null) transferConfirmation.cancel(false);
        extensionRegistration.close(); java.util.List.copyOf(previewDialogs).forEach(JDialog::dispose); previewDialogs.clear(); cancelTransfer(); unbind.run(); dismissPopups();
        checksumDialogs.forEach(SftpChecksumDialog::dispose); checksumDialogs.clear();
        if (propertiesDialog != null) { propertiesDialog.dispose(); propertiesDialog = null; }
        local.sequence++; remote.sequence++;
    }
}
