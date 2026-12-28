package com.jlshell.ui.swing;

import com.jlshell.plugin.loader.PluginNotifications;
import com.jlshell.plugin.api.PluginMetadata;
import com.jlshell.plugin.api.PluginScope;
import com.jlshell.plugin.loader.store.*;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.PluginUpdates.State;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Native marketplace and installed-plugin manager. Plugin settings are created lazily on EDT. */
public final class SwingPluginSettingsPage extends JPanel implements AutoCloseable {
    public record Entry(PluginMetadata metadata, boolean enabled, PluginIcons.Source icon, Supplier<JComponent> settings) {}
    public interface Runtime {
        CompletableFuture<List<Entry>> entries();
        CompletableFuture<Void> enable(Entry entry, boolean enabled);
        CompletableFuture<Void> deactivate(String id);
        CompletableFuture<Void> reload();
        SwingPreferencesDialog.Page preferences(String id);
        void removeProgram(String id);
        void replaceProgram(String id, String version, Path jar);
    }
    private final I18nService i18n;
    private final Runtime runtime;
    private final String hostVersion;
    private final PluginStoreClient client;
    private final PluginInstaller installer;
    private final JPanel cards = new JPanel(new CardLayout());
    private final JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    private final JToggleButton marketTab, installedTab;
    private final DefaultListModel<Entry> installedModel = new DefaultListModel<>();
    private final DefaultListModel<PluginStoreListing> marketModel = new DefaultListModel<>();
    private final JList<Entry> installedList = new JList<>(installedModel) { @Override public boolean getScrollableTracksViewportWidth() { return true; } };
    private final JList<PluginStoreListing> marketList = new JList<>(marketModel) { @Override public boolean getScrollableTracksViewportWidth() { return true; } };
    private final JTextField installedSearch = new JTextField(), marketSearch = new JTextField();
    private final JComboBox<String> installedScope, marketScope;
    private final JPanel installedDetail = new JPanel(new BorderLayout()), marketDetail = new JPanel(new BorderLayout());
    private final JLabel installedStatus = new JLabel(" "), marketStatus = new JLabel(" ");
    private final JProgressBar progress = new JProgressBar(0, 100);
    private final JButton search, updates;
    private final Map<String, JComponent> settingsPages = new HashMap<>();
    private List<Entry> installed = List.of();
    private JButton marketInstall;
    private JButton installedUpdate;
    private Map<String, PluginStoreListing> catalog = Map.of();
    private boolean closed, operating, installedReady, approved, catalogReady;
    private long installedRevision;
    private long searchRevision, detailRevision;

    public SwingPluginSettingsPage(String baseUrl, String hostVersion, I18nService i18n, Runtime runtime) {
        super(new BorderLayout());
        this.i18n = i18n;
        this.runtime = runtime;
        this.hostVersion = hostVersion;
        client = new PluginStoreClient(baseUrl, java.util.concurrent.ForkJoinPool.commonPool());
        Path home = Path.of(System.getProperty("user.home"), ".jlshell");
        String override = System.getProperty("jlshell.preview.programPlugins", "");
        Path programRoot = override.isBlank() ? home.resolve("program-plugins") : Path.of(override);
        installer = new PluginInstaller(client, programRoot, home.resolve("plugins"));
        installedScope = scopes();
        marketScope = scopes();
        search = new JButton(i18n.get("plugins.store.searchButton"));
        updates = new JButton(i18n.get("plugins.store.checkUpdates"));
        SettingsStyle.page(this);
        installedList.setName("plugins.installedList");
        marketList.setName("plugins.marketList");
        installedList.setCellRenderer((list, entry, index, selected, focused) -> {
            var meta = entry.metadata();
            var next = updateFor(meta);
            String version = meta.version() + (next == null ? "" : " → " + next.latestVersion());
            return cell(list, meta.displayName(), meta.description(), scopeName(meta.scope()) + "   ·   " + version,
                    next == null ? i18n.get(entry.enabled() ? "plugins.store.enabled" : "plugins.store.disabled")
                            : i18n.get("plugins.store.available"), entry.icon(), selected);
        });
        marketList.setCellRenderer((list, entry, index, selected, focused) -> {
            State state = stateOf(entry);
            String badge = switch (state) {
                case UPDATE -> i18n.get("plugins.store.available");
                case CURRENT, LOCAL_NEWER, UNKNOWN -> i18n.get("plugins.store.installedBadge");
                default -> null;
            };
            String version = state == State.UPDATE ? local(entry).version() + " → " + entry.latestVersion()
                    : entry.latestVersion() + "   ·   ↓ " + entry.downloads();
            return cell(list, entry.displayName(), entry.description(), scopeName(entry.scope()) + "   ·   " + version,
                    badge, marketIcon(entry), selected);
        });
        WorkbenchControls.search(marketSearch, i18n.get("plugins.store.search"));
        WorkbenchControls.search(installedSearch, i18n.get("plugins.store.searchInstalled"));
        progress.setVisible(false);
        marketDetail.add(empty("plugins.store.selectHint"));
        installedDetail.add(empty("plugins.store.selectInstalledHint"));
        cards.add(workspace(marketSearch, marketScope, search, marketList, marketDetail, marketStatus, progress), "market");
        cards.add(workspace(installedSearch, installedScope, updates, installedList, installedDetail, installedStatus, null), "installed");
        marketTab = sectionButton(i18n.get("plugins.store.marketplace"), true);
        installedTab = sectionButton(i18n.get("plugins.store.installed", 0), false);
        marketTab.setName("settings.pluginTab.0");
        installedTab.setName("settings.pluginTab.1");
        ButtonGroup group = new ButtonGroup();
        group.add(marketTab); group.add(installedTab);
        marketTab.addActionListener(event -> ((CardLayout) cards.getLayout()).show(cards, "market"));
        installedTab.addActionListener(event -> ((CardLayout) cards.getLayout()).show(cards, "installed"));
        header.setOpaque(false);
        header.add(marketTab); header.add(installedTab);
        putClientProperty("jlshell.header", header);
        add(cards);
        search.addActionListener(event -> search());
        marketSearch.addActionListener(event -> search());
        marketScope.addActionListener(event -> filterMarket(null));
        installedScope.addActionListener(event -> filterInstalled());
        installedSearch.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { filterInstalled(); }
            public void removeUpdate(DocumentEvent event) { filterInstalled(); }
            public void changedUpdate(DocumentEvent event) { filterInstalled(); }
        });
        marketList.addListSelectionListener(event -> { if (!event.getValueIsAdjusting()) showMarket(marketList.getSelectedValue()); });
        installedList.addListSelectionListener(event -> { if (!event.getValueIsAdjusting()) showInstalled(installedList.getSelectedValue()); });
        updates.addActionListener(event -> {
            if (!installedReady) refreshInstalled();
            search();
        });
        SettingsStyle.controls(this);
        refreshInstalled();
        search();
    }

    private static JToggleButton sectionButton(String text, boolean selected) {
        var button = new JToggleButton(text, selected) {
            @Override protected void paintComponent(Graphics graphics) {
                if (isSelected() || getModel().isRollover()) {
                    Graphics2D g = (Graphics2D) graphics.create();
                    try {
                        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g.setColor(isSelected() ? selectionColor() : SwingTheme.color("frame"));
                        g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                    } finally { g.dispose(); }
                }
                super.paintComponent(graphics);
            }
        };
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        return button;
    }

    private static Color selectionColor() {
        return com.formdev.flatlaf.util.ColorFunctions.mix(UIManager.getColor("Component.focusColor"),
                SwingTheme.color("canvas"), .20f);
    }

    SwingPreferencesDialog.Page preferences(String id) {
        return runtime.preferences(id);
    }

    private String scopeName(PluginScope scope) {
        return i18n.get(scope == PluginScope.PROGRAM ? "plugins.filter.program" : "plugins.filter.session");
    }

    private PluginIcons.Source marketIcon(PluginStoreListing listing) {
        return PluginIcons.remote(client.iconLocation(listing.iconUrl()));
    }

    private JComboBox<String> scopes() {
        return new JComboBox<>(new String[]{i18n.get("plugins.filter.all"), i18n.get("plugins.filter.program"), i18n.get("plugins.filter.session")});
    }
    private PluginScope selectedScope(JComboBox<?> scope) {
        return switch (scope.getSelectedIndex()) { case 1 -> PluginScope.PROGRAM; case 2 -> PluginScope.SESSION; default -> null; };
    }
    private JComponent workspace(JTextField query, JComboBox<String> scope, JButton action, JList<?> list,
                                 JPanel detail, JLabel status, JProgressBar progressBar) {
        JPanel controls = new JPanel(new BorderLayout(8, 0));
        controls.add(query);
        controls.add(scope, BorderLayout.EAST);
        if (action == search) {
            // Use the search glyph itself for explicit searches. Pressing Enter also submits.
            query.putClientProperty("JTextField.leadingIcon", null);
            search.setToolTipText(search.getText());
            search.getAccessibleContext().setAccessibleName(search.getText());
            search.setText(null);
            search.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.SEARCH));
            search.putClientProperty("JButton.buttonType", "toolBarButton");
            query.putClientProperty("JTextField.leadingComponent", search);
        }
        JPanel left = new JPanel(new BorderLayout(0, 8));
        left.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 12));
        status.addPropertyChangeListener("text", e -> status.setToolTipText(status.getText()));
        SettingsStyle.secondary(status);
        left.setMinimumSize(new Dimension(230, 100));
        left.add(controls, BorderLayout.NORTH);
        JScrollPane listScroll = new JScrollPane(list);
        listScroll.setBorder(BorderFactory.createEmptyBorder());
        listScroll.setOpaque(false);
        listScroll.getViewport().setOpaque(false);
        list.setOpaque(false);
        listScroll.setName("plugins.listScroll");
        listScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        left.add(listScroll);
        JPanel footer = new JPanel(new BorderLayout(0, 6));
        footer.add(status);
        if (progressBar != null) footer.add(progressBar, BorderLayout.NORTH);
        if (action == updates) footer.add(updates, BorderLayout.EAST);
        left.add(footer, BorderLayout.SOUTH);
        detail.setMinimumSize(new Dimension(280, 100));
        detail.setBorder(BorderFactory.createEmptyBorder(4, 20, 4, 0));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, detail);
        split.setDividerSize(3);
        split.setResizeWeight(.4);
        split.setDividerLocation(330);
        split.setBorder(BorderFactory.createEmptyBorder());
        return split;
    }

    private JComponent cell(JList<?> list, String name, String description, String metadata, String state, PluginIcons.Source icon, boolean selected) {
        JPanel panel = new JPanel(new BorderLayout(12, 0)) {
            @Override protected void paintComponent(Graphics graphics) {
                if (!selected) return;
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(selectionColor());
                    g.fillRoundRect(0, 2, getWidth(), getHeight() - 4, 14, 14);
                } finally { g.dispose(); }
            }
        };
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        panel.add(artwork(name, icon, 40), BorderLayout.WEST);
        JPanel text = new JPanel(new GridLayout(0, 1, 0, 3));
        text.setOpaque(false);
        JLabel title = plain(name);
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        JPanel caption = new JPanel(new BorderLayout(6, 0));
        caption.setOpaque(false);
        caption.add(title);
        if (state != null) {
            JLabel badge = plain(state);
            boolean update = state.equals(i18n.get("plugins.store.available"));
            if (!update && !state.equals(i18n.get("plugins.store.disabled")))
                badge.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.CHECK));
            badge.setFont(title.getFont().deriveFont(Font.PLAIN, Math.max(11f, title.getFont().getSize2D() - 2)));
            if (update) {
                badge.setForeground(com.formdev.flatlaf.util.ColorFunctions.mix(UIManager.getColor("Component.focusColor"),
                        list.getForeground(), .55f));
                badge.setFont(badge.getFont().deriveFont(Font.BOLD));
            } else SettingsStyle.secondary(badge);
            caption.add(badge, BorderLayout.EAST);
        }
        text.add(caption);
        if (description != null && !description.isBlank() && !description.equals(name))
            text.add(SettingsStyle.secondary(plain(description)));
        JLabel info = SettingsStyle.secondary(plain(metadata));
        info.setFont(info.getFont().deriveFont(Math.max(11f, info.getFont().getSize2D() - 1)));
        text.add(info);
        panel.add(text);
        panel.setPreferredSize(new Dimension(1, Math.max(84, 30 + 3 * list.getFontMetrics(list.getFont()).getHeight())));
        return panel;
    }

    private static JLabel artwork(String name, PluginIcons.Source source, int size) {
        return new JLabel(PluginIcons.icon(name, source, size, false)) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    int y = (getHeight() - size) / 2;
                    g.clip(new java.awt.geom.RoundRectangle2D.Float(0, y, size, size, 14, 14));
                    // Give transparent, dark line artwork a contrasting backing in dark mode.
                    g.setColor(new Color(0xe3e7ee));
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.fillRoundRect(1, y + 1, size - 2, size - 2, size / 2, size / 2);
                    super.paintComponent(g);
                } finally { g.dispose(); }
            }
        };
    }

    private void search() {
        long revision = ++searchRevision;
        search.setEnabled(false);
        updates.setEnabled(false);
        catalogReady = false;
        marketStatus.setText(i18n.get("plugins.store.loading"));
        installedStatus.setText(i18n.get("plugins.store.checkingUpdates"));
        PluginUpdates.catalog(client, hostVersion, i18n.getLocale()).whenComplete((items, error) -> SwingUtilities.invokeLater(() -> {
            if (closed || revision != searchRevision) return;
            search.setEnabled(true);
            updates.setEnabled(true);
            if (error != null) {
                fail(marketStatus, error);
                fail(installedStatus, error);
                return;
            }
            catalogReady = true;
            catalog = items;
            var selected = marketList.getSelectedValue();
            filterMarket(selected == null ? null : selected.pluginId());
            refreshUpdates();
        }));
    }

    private void filterMarket(String preferred) {
        String query = marketSearch.getText().strip().toLowerCase(Locale.ROOT);
        PluginScope scope = selectedScope(marketScope);
        marketModel.clear();
        int index = 0;
        for (var listing : catalog.values()) {
            if (scope != null && listing.scope() != scope) continue;
            String searchable = listing.pluginId() + " " + listing.displayName() + " " + listing.description();
            if (!searchable.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (listing.pluginId().equals(preferred)) index = marketModel.size();
            marketModel.addElement(listing);
            var source = marketIcon(listing);
            if (source != null) source.image().thenRun(marketList::repaint);
        }
        marketStatus.setText(i18n.get("plugins.store.results", marketModel.size()));
        if (!marketModel.isEmpty()) {
            marketList.setSelectedIndex(index);
            marketList.ensureIndexIsVisible(index);
        }
    }

    private void refreshInstalled() {
        refreshInstalled(null);
    }

    private void refreshInstalled(String successMessage) {
        long revision = ++installedRevision;
        installedReady = false;
        refreshInstallButton();
        runtime.entries().whenComplete((entries, error) -> SwingUtilities.invokeLater(() -> {
            if (closed || revision != installedRevision) return;
            if (error != null) {
                fail(installedStatus, error);
                fail(marketStatus, error);
                if (marketInstall != null) marketInstall.setText(i18n.get("plugins.store.unknownVersion"));
                return;
            }
            installedReady = true;
            closeSettingsPages();
            installed = List.copyOf(entries);
            for (var entry : installed) if (entry.icon() != null) entry.icon().image().thenRun(installedList::repaint);
            filterInstalled();
            refreshUpdates();
            if (successMessage != null) installedStatus.setText(successMessage);
        }));
    }

    private void filterInstalled() {
        if (closed) return;
        Entry selected = installedList.getSelectedValue();
        String query = installedSearch.getText().strip().toLowerCase(Locale.ROOT);
        PluginScope scope = selectedScope(installedScope);
        installedModel.clear();
        installedModel.addAll(installed.stream().filter(entry -> (scope == null || scope == entry.metadata().scope())
                && (query.isBlank() || (entry.metadata().displayName() + " " + entry.metadata().id()).toLowerCase(Locale.ROOT).contains(query))).toList());
        if (selected != null) for (int i = 0; i < installedModel.size(); i++) {
            var item = installedModel.get(i).metadata();
            if (item.scope() == selected.metadata().scope() && item.id().equals(selected.metadata().id())) {
                installedList.setSelectedIndex(i);
                break;
            }
        }
        if (installedList.getSelectedIndex() < 0 && !installedModel.isEmpty()) installedList.setSelectedIndex(0);
    }

    private PluginMetadata local(PluginStoreListing listing) {
        return installed.stream().map(Entry::metadata).filter(m -> m.id().equals(listing.pluginId())).findFirst().orElse(null);
    }

    private State stateOf(PluginStoreListing listing) {
        if (!installedReady) return State.LOADING;
        var meta = local(listing);
        if (meta == null) return State.INSTALL;
        if (meta.scope() != listing.scope()) return State.CONFLICT;
        return PluginUpdates.compare(meta.version(), listing.latestVersion());
    }

    private PluginStoreListing updateFor(PluginMetadata meta) {
        var listing = catalog.get(meta.id());
        return listing != null && meta.scope() == listing.scope()
                && PluginUpdates.compare(meta.version(), listing.latestVersion()) == State.UPDATE ? listing : null;
    }

    private void refreshUpdates() {
        long count = installed.stream().filter(entry -> updateFor(entry.metadata()) != null).count();
        String title = i18n.get("plugins.store.installed", installed.size());
        installedTab.setText(count == 0 ? title : title + "  ·  " + i18n.get("plugins.store.updatesAvailable", count));
        if (installedReady && catalogReady) {
            boolean comparable = installed.stream().map(entry -> catalog.get(entry.metadata().id()))
                    .filter(Objects::nonNull).map(this::stateOf)
                    .anyMatch(state -> state == State.CURRENT || state == State.LOCAL_NEWER);
            installedStatus.setText(i18n.get(count > 0 ? "plugins.store.updatesAvailable" :
                    comparable ? "plugins.store.upToDate" : "plugins.store.noMatch", count));
        }
        refreshUpdateLink();
        installedList.repaint();
        marketList.repaint();
        refreshInstallButton();
    }

    private void refreshUpdateLink() {
        if (installedUpdate != null && installedList.getSelectedValue() != null) {
            var listing = updateFor(installedList.getSelectedValue().metadata());
            installedUpdate.setVisible(listing != null);
            if (listing != null) installedUpdate.setText(i18n.get("plugins.store.viewUpdate", listing.latestVersion()));
        }
    }

    private void refreshInstallButton() {
        var listing = marketList.getSelectedValue();
        JButton button = marketInstall;
        if (listing == null || button == null) return;
        State state = stateOf(listing);
        boolean primary = state.actionable() && approved;
        button.setText(i18n.get(state.key));
        button.setEnabled(primary && !operating);
        button.setToolTipText(state == State.UPDATE ? local(listing).version() + " → " + listing.latestVersion() : null);
        button.putClientProperty("JLShell.primaryAction", primary);
        if (!primary) {
            button.setBackground(UIManager.getColor("Button.background"));
            button.setForeground(UIManager.getColor("Button.foreground"));
        }
        SettingsStyle.controls(button);
    }

    private void showMarket(PluginStoreListing listing) {
        long revision = ++detailRevision;
        marketInstall = null;
        if (listing == null) { replace(marketDetail, empty("plugins.store.selectHint")); return; }
        replace(marketDetail, empty("plugins.store.loading"));
        client.detail(listing.pluginId(), i18n.getLocale(), hostVersion).whenComplete((detail, error) -> SwingUtilities.invokeLater(() -> {
            if (closed || revision != detailRevision) return;
            if (error != null) { fail(marketStatus, error); replace(marketDetail, text(marketStatus.getText())); return; }
            PluginStoreVersion version = detail == null ? null : detail.versions().stream().filter(PluginStoreVersion::approved)
                    .filter(item -> item.version().equals(listing.latestVersion())).findFirst().orElse(null);
            JPanel body = new JPanel(new BorderLayout(0, 16));
            JButton install = new JButton();
            marketInstall = install;
            install.setName("plugins.install");
            approved = version != null;
            refreshInstallButton();
            install.addActionListener(event -> install(listing, version, install));
            body.add(heading(marketIcon(listing), listing.displayName(), listing.author() + "   ·   " + scopeName(listing.scope()), install), BorderLayout.NORTH);
            JTabbedPane details = detailTabs();
            String description = listing.description();
            if (version == null) description = Objects.toString(description, "") + "\n" + i18n.get("plugins.store.noApprovedVersion");
            details.addTab(i18n.get("plugins.store.overview"), information(description,
                    "version", listing.latestVersion(), "size", version == null ? "—" : humanSize(version.size()),
                    "downloads", String.format(i18n.getLocale(), "%,d", listing.downloads()),
                    "updated", listing.updatedAt() == null ? null : java.time.format.DateTimeFormatter
                            .ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(i18n.getLocale())
                            .withZone(java.time.ZoneId.systemDefault()).format(listing.updatedAt())));
            details.addTab(i18n.get("plugins.store.releaseNotes"), text(version == null ? "—" : version.releaseNotes()));
            details.addTab(i18n.get("plugins.store.additionalInfo"), information(null,
                    "id", listing.pluginId(), "author", listing.author(), "scope", scopeName(listing.scope()),
                    "hostRange", hostRange(listing.minHostVersion(), listing.maxHostVersion())));
            body.add(details);
            SettingsStyle.controls(body);
            replace(marketDetail, body);
        }));
    }

    private void showInstalled(Entry entry) {
        installedUpdate = null;
        if (entry == null) { replace(installedDetail, empty("plugins.store.selectInstalledHint")); return; }
        JPanel body = new JPanel(new BorderLayout(0, 16));
        JButton toggle = new JButton(i18n.get(entry.enabled() ? "plugins.store.disable" : "plugins.store.enable"));
        toggle.setEnabled(!operating);
        toggle.addActionListener(event -> confirm(entry.enabled(), i18n.get("plugins.store.disableTitle"),
                i18n.get("plugins.store.disableMessage", entry.metadata().displayName()), i18n.get("plugins.store.disable"), () -> {
                    if (operating) return;
                    operating = true;
                    toggle.setEnabled(false);
                    runtime.enable(entry, !entry.enabled()).whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
                        operating = false;
                        if (closed) return;
                        if (error != null) { fail(installedStatus, error); toggle.setEnabled(true); refreshInstallButton(); }
                        else {
                            if (entry.metadata().scope() == PluginScope.PROGRAM)
                                firePropertyChange("program.replaced", null, entry.metadata().id());
                            refreshInstalled(i18n.get(entry.enabled() ? "plugins.store.disabledMessage" : "plugins.store.enabledMessage", entry.metadata().displayName()));
                        }
                    }));
                }));
        JButton uninstall = new JButton(i18n.get("plugins.store.uninstall"));
        uninstall.setEnabled(false);
        CompletableFuture.supplyAsync(() -> installer.findInstalled(entry.metadata().id()).stream().anyMatch(item -> item.scope() == entry.metadata().scope()))
                .thenAccept(removable -> SwingUtilities.invokeLater(() -> { if (!closed) uninstall.setEnabled(removable && !operating); }));
        uninstall.addActionListener(event -> confirm(true, i18n.get("plugins.store.uninstallTitle"),
                i18n.get("plugins.store.uninstallMessage", entry.metadata().displayName()), i18n.get("plugins.store.uninstall"), () -> uninstall(entry)));
        JButton diagnostics=new JButton(i18n.get("plugin.diagnostics"));
        diagnostics.addActionListener(event -> {
            var rows=com.jlshell.core.support.PerformanceTrace.recentEvents().stream()
                    .filter(trace -> trace.subject().contains(entry.metadata().id())).toList();
            Object[][] data=rows.stream().map(trace -> new Object[]{trace.operation(),trace.stage(),trace.durationMs(),trace.outcome()}).toArray(Object[][]::new);
            JTable table=new JTable(new javax.swing.table.DefaultTableModel(data,new Object[]{i18n.get("plugin.diagnostics.operation"),i18n.get("plugin.diagnostics.stage"),i18n.get("plugin.diagnostics.duration"),i18n.get("plugin.diagnostics.outcome")}) {
                @Override public boolean isCellEditable(int row,int column) { return false; }
            });
            JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(this),i18n.get("plugin.diagnostics")+" · "+entry.metadata().displayName());
            JPanel panel=new JPanel(new BorderLayout(8,8)); panel.add(new JScrollPane(table));
            JPanel footer=new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT));
            var tasks=com.jlshell.plugin.loader.HostExtensionRegistry.tasks(entry.metadata().id());
            footer.add(new JLabel(i18n.get("plugin.diagnostics.tasks")+" · "+tasks.size()));
            JButton cancelTasks=new JButton(i18n.get("plugin.diagnostics.cancelTasks")); cancelTasks.setEnabled(!tasks.isEmpty());
            cancelTasks.addActionListener(e -> { com.jlshell.plugin.loader.HostExtensionRegistry.tasks(entry.metadata().id()).forEach(task -> task.cancel().run()); cancelTasks.setEnabled(false); });
            footer.add(cancelTasks); panel.add(footer,BorderLayout.SOUTH);
            SettingsStyle.controls(footer);
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            dialog.add(panel);
            SwingDialogChrome.configureForm(dialog);
            dialog.setSize(760,420); dialog.setLocationRelativeTo(this); dialog.setVisible(true);
        });
        installedUpdate = new JButton();
        installedUpdate.setName("plugins.viewUpdate");
        installedUpdate.putClientProperty("JLShell.primaryAction", true);
        installedUpdate.addActionListener(event -> {
            marketSearch.setText("");
            if (marketScope.getSelectedIndex() != 0) marketScope.setSelectedIndex(0);
            if (marketModel.indexOf(catalog.get(entry.metadata().id())) < 0) filterMarket(entry.metadata().id());
            else marketList.setSelectedValue(catalog.get(entry.metadata().id()), true);
            marketTab.doClick();
        });
        body.add(heading(entry.icon(), entry.metadata().displayName(), entry.metadata().author() + "  ·  " + scopeName(entry.metadata().scope()) + "  ·  " + entry.metadata().version(), installedUpdate, toggle, uninstall, diagnostics), BorderLayout.NORTH);
        JTabbedPane detailTabs = detailTabs();
        PluginMetadata metadata = entry.metadata();
        String description = (Objects.toString(metadata.description(), "") + "\n\n"
                + Objects.toString(metadata.compatibilityWarning(), "")).strip();
        String range = hostRange(metadata.minHostVersionInclusive(), metadata.maxHostVersionInclusive());
        String compatibility = i18n.get("plugins.compat." + metadata.compatibilityStatus().name().toLowerCase(Locale.ROOT));
        JPanel overview = new PluginPanel(new BorderLayout(0, 12), entry.enabled() && entry.settings() != null);
        if (entry.enabled() && entry.settings() != null) {
            String key = entry.metadata().scope() + ":" + entry.metadata().id();
            JComponent page = settingsPages.computeIfAbsent(key, ignored -> settings(entry));
            page.putClientProperty("jlshell.ideaForm", false);
            overview.add(text(description), BorderLayout.NORTH);
            overview.add(page);
        } else {
            overview.add(information(description, "version", metadata.version(), "hostRange", range,
                    "status", compatibility));
        }
        detailTabs.addTab(i18n.get("plugins.store.overview"), overview);
        detailTabs.addTab(i18n.get("plugins.store.additionalInfo"), information(null,
                "id", metadata.id(), "author", metadata.author(), "scope", scopeName(metadata.scope()),
                "hostRange", range, "status", compatibility));
        body.add(detailTabs);
        replace(installedDetail, body);
        refreshUpdateLink();
        SettingsStyle.controls(body);
    }

    static JTabbedPane detailTabs() {
        var tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        // FlatLaf uses a separate underline while the focus is in the list or search field.
        tabs.putClientProperty("FlatLaf.style", "underlineColor: $Component.focusColor; inactiveUnderlineColor: $Component.focusColor;"
                + " background: $Panel.background; selectedBackground: $Panel.background; focusColor: $Panel.background;"
                + " tabHeight: 36; tabInsets: 0,14,0,14; tabAreaInsets: 0,0,0,0; contentSeparatorHeight: 1");
        return tabs;
    }

    private static String hostRange(String min, String max) {
        if (min == null || min.isBlank()) return max == null || max.isBlank() ? "—" : "≤ " + max;
        return max == null || max.isBlank() ? "≥ " + min : min + " – " + max;
    }

    private JComponent information(String description, String... fields) {
        var content = new JPanel(new BorderLayout(0, 18));
        content.setBorder(BorderFactory.createEmptyBorder(16, 1, 12, 1));
        if (description != null && !description.isBlank()) {
            var summary = new JTextArea(description);
            summary.setFont(UIManager.getFont("Label.font"));
            summary.setEditable(false);
            summary.setLineWrap(true);
            summary.setWrapStyleWord(true);
            summary.setBorder(BorderFactory.createEmptyBorder());
            summary.putClientProperty("jlshell.ideaForm", false);
            summary.setOpaque(false);
            content.add(summary, BorderLayout.NORTH);
        }
        var facts = new JPanel(new GridLayout(0, 1)) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(SwingTheme.color("frame"));
                    g.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
                } finally { g.dispose(); }
            }
        };
        facts.setOpaque(false);
        facts.setBorder(BorderFactory.createEmptyBorder(3, 14, 3, 14));
        for (int i = 0; i < fields.length; i += 2) {
            String value = fields[i + 1];
            if (value == null || value.isBlank()) continue;
            var line = new JPanel(new BorderLayout(12, 0));
            line.setOpaque(false);
            line.setBorder(BorderFactory.createCompoundBorder(facts.getComponentCount() == 0 ? null
                    : SwingTheme.border(1, 0, 0, 0), BorderFactory.createEmptyBorder(9, 0, 9, 0)));
            line.add(SettingsStyle.secondary(plain(i18n.get("plugins.field." + fields[i]))), BorderLayout.WEST);
            var label = new JTextField(value);
            label.setEditable(false);
            label.setBorder(BorderFactory.createEmptyBorder());
            label.setOpaque(false);
            label.putClientProperty("jlshell.ideaForm", false);
            label.setHorizontalAlignment(SwingConstants.RIGHT);
            label.setToolTipText(value);
            line.add(label);
            facts.add(line);
        }
        content.add(facts);
        return SettingsStyle.scroll(content);
    }

    private JComponent settings(Entry entry) {
        try {
            var page = Objects.requireNonNull(entry.settings().get());
            if (entry.metadata().scope() == PluginScope.PROGRAM)
                PluginNotifications.attachAgent(page, entry.metadata().id(), null, PluginNotifications.AGENT_SETTINGS);
            return page;
        }
        catch (RuntimeException | LinkageError error) {
            org.slf4j.LoggerFactory.getLogger(SwingPluginSettingsPage.class).warn("Cannot create settings for plugin {}", entry.metadata().id(), error);
            return text(i18n.get("plugins.settingsUnavailableMessage", entry.metadata().displayName()));
        }
    }

    private void install(PluginStoreListing listing, PluginStoreVersion version, JButton button) {
        if (operating || version == null || !stateOf(listing).actionable()) return;
        operating = true;
        button.setEnabled(false);
        CompletableFuture.supplyAsync(() -> installer.findInstalled(listing.pluginId())).whenComplete((existing, error) -> SwingUtilities.invokeLater(() -> {
            if (closed) { operating = false; return; }
            if (error != null) { operating = false; refreshInstallButton(); fail(marketStatus, error); return; }
            if (installed.stream().anyMatch(entry -> entry.metadata().id().equals(listing.pluginId())) && existing.isEmpty()) {
                operating = false; refreshInstallButton(); marketStatus.setText(i18n.get("plugins.store.bundledConflict")); return;
            }
            if (existing.stream().anyMatch(item -> item.scope() != listing.scope())) {
                operating = false; refreshInstallButton(); marketStatus.setText(i18n.get("plugins.store.scopeConflict")); return;
            }
            for (var artifact : existing) {
                var state = PluginUpdates.compare(artifact.version(), version.version());
                if (state != State.UPDATE) {
                    operating = false;
                    refreshInstallButton();
                    button.setEnabled(false);
                    button.setText(i18n.get(state.key));
                    marketStatus.setText(i18n.get(state.key));
                    return;
                }
            }
            String previous = existing.stream().map(PluginInstaller.InstalledArtifact::version).filter(Objects::nonNull).distinct().collect(java.util.stream.Collectors.joining(", "));
            confirm(!existing.isEmpty(), i18n.get("plugins.store.replaceTitle"),
                    i18n.get(listing.scope() == PluginScope.PROGRAM ? "plugins.store.hotReplace" : "plugins.store.replaceMessage", listing.displayName(), previous, version.version()), i18n.get("plugins.store.replace"),
                    accepted -> {
                        if (!accepted || closed) { operating = false; refreshInstallButton(); return; }
                        progress.setVisible(true);
                        progress.setValue(0);
                        marketStatus.setText(i18n.get("plugins.store.installing"));
                        var switching = new java.util.concurrent.atomic.AtomicBoolean();
                        CompletableFuture.supplyAsync(() -> installer.install(listing, version,
                                () -> { if (listing.scope() == PluginScope.SESSION) runtime.deactivate(listing.pluginId()).join(); },
                                value -> SwingUtilities.invokeLater(() -> { if (!closed) progress.setValue((int) Math.round(value * 100)); }),
                                listing.scope() == PluginScope.PROGRAM
                                        ? jar -> {
                                            switching.set(true);
                                            runtime.replaceProgram(listing.pluginId(), version.version(), jar);
                                        } : null))
                                .thenCompose(result -> listing.scope() == PluginScope.SESSION ? runtime.reload() : CompletableFuture.completedFuture(null))
                                .whenComplete((result, failure) -> SwingUtilities.invokeLater(() -> {
                                    operating = false;
                                    if (closed) return;
                                    progress.setVisible(false);
                                    if (failure != null) refreshInstallButton();
                                    if (switching.get()) firePropertyChange("program.replaced", null, listing.pluginId());
                                    if (failure == null || switching.get()) refreshInstalled();
                                    if (failure != null) fail(marketStatus, failure);
                                    else marketStatus.setText(i18n.get(listing.scope() == PluginScope.SESSION
                                            ? "plugins.store.installedSession" : "plugins.store.installedProgram"));
                                }));
                    });
        }));
    }

    private void uninstall(Entry entry) {
        if (operating) return;
        operating = true;
        installedStatus.setText(i18n.get("plugins.store.uninstalling"));
        CompletableFuture.supplyAsync(() -> installer.uninstall(entry.metadata().id(), entry.metadata().scope(),
                () -> { if (entry.metadata().scope() == PluginScope.SESSION) runtime.deactivate(entry.metadata().id()).join(); }))
                .thenCompose(result -> {
                    if (!result.removed()) throw new IllegalStateException(i18n.get("plugins.store.notRemovable"));
                    if (entry.metadata().scope() == PluginScope.SESSION) return runtime.reload();
                    runtime.removeProgram(entry.metadata().id());
                    return CompletableFuture.completedFuture(null);
                }).whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
                    operating = false;
                    if (closed) return;
                    refreshInstallButton();
                    if (error != null) { fail(installedStatus, error); return; }
                    if (entry.metadata().scope() == PluginScope.PROGRAM)
                        firePropertyChange("program.replaced", null, entry.metadata().id());
                    refreshInstalled(i18n.get(entry.metadata().scope() == PluginScope.SESSION ? "plugins.store.uninstalledSession" : "plugins.store.uninstalledProgram"));
                }));
    }

    private void confirm(boolean needed, String title, String message, String action, Runnable accepted) {
        confirm(needed, title, message, action, value -> { if (value && !closed) accepted.run(); });
    }
    private void confirm(boolean needed, String title, String message, String action, java.util.function.Consumer<Boolean> accepted) {
        if (!needed) { accepted.accept(true); return; }
        SwingMessages.confirmNamed(title, "jlshell.plugins.confirm", message, action, i18n).thenAccept(accepted);
    }
    private static JLabel plain(String value) {
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(value);
        return label;
    }

    private JPanel heading(PluginIcons.Source source, String title, String subtitle, JButton... actions) {
        JPanel heading = new JPanel(new BorderLayout(0, 10));
        JPanel labels = new JPanel(new GridLayout(2, 1, 0, 4));
        JLabel name = plain(title);
        name.setName("plugins.detail.title");
        name.setFont(name.getFont().deriveFont(Font.BOLD, name.getFont().getSize2D() + 6));
        labels.add(name);
        JLabel detail = SettingsStyle.secondary(plain(subtitle));
        detail.setToolTipText(subtitle);
        labels.add(detail);
        name.setToolTipText(title);
        JPanel identity = new JPanel(new BorderLayout(14, 0));
        identity.add(artwork(title, source, 52), BorderLayout.WEST);
        identity.add(labels);
        heading.add(identity);
        JPanel buttons = SettingsStyle.row();
        for (JButton button : actions) buttons.add(button);
        if (actions.length == 1) {
            JPanel action = new JPanel(new GridBagLayout());
            var position = new GridBagConstraints();
            position.weightx = 1;
            position.anchor = GridBagConstraints.LINE_START;
            action.add(buttons, position);
            heading.add(action, BorderLayout.EAST);
            heading.addComponentListener(new java.awt.event.ComponentAdapter() {
                @Override public void componentResized(java.awt.event.ComponentEvent event) {
                    boolean fits = identity.getPreferredSize().width + action.getPreferredSize().width + 12 <= heading.getWidth();
                    String position = fits ? BorderLayout.EAST : BorderLayout.SOUTH;
                    if (!position.equals(((BorderLayout) heading.getLayout()).getConstraints(action))) {
                        heading.add(action, position);
                        heading.revalidate();
                    }
                }
            });
        } else heading.add(buttons, BorderLayout.SOUTH);
        return heading;
    }
    private JComponent empty(String key) { return text(i18n.get(key)); }
    private static JComponent text(String value) {
        JTextArea text = new JTextArea(Objects.toString(value, ""));
        text.setEditable(false);
        text.setOpaque(false);
        text.setFont(UIManager.getFont("Label.font"));
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JScrollPane scroll = new JScrollPane(text);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        return scroll;
    }
    private void fail(JLabel label, Throwable error) {
        while (error.getCause() != null) {
            if (error instanceof java.nio.file.FileSystemException) break;
            error = error.getCause();
        }
        if (error instanceof java.nio.file.FileSystemException file && file.getFile() != null
                && file.getFile().endsWith(".jar")) {
            label.setText(i18n.get("plugins.store.fileBusy"));
            label.setToolTipText(file.getMessage());
            return;
        }
        label.setText(i18n.get("plugins.store.error", Objects.toString(error.getMessage(), error.getClass().getSimpleName())));
    }
    private static String humanSize(long bytes) { return String.format(Locale.ROOT, "%.1f MB", bytes / (1024d * 1024d)); }
    private static void replace(JPanel parent, JComponent content) {
        parent.removeAll(); parent.add(content); parent.revalidate(); parent.repaint();
    }
    private void closeSettingsPages() {
        settingsPages.values().forEach(page -> {
            if (page instanceof AutoCloseable resource) try { resource.close(); }
            catch (Exception error) { org.slf4j.LoggerFactory.getLogger(SwingPluginSettingsPage.class).warn("Cannot close plugin settings", error); }
        });
        settingsPages.clear();
    }
    @Override public void close() { closed = true; closeSettingsPages(); }
}
