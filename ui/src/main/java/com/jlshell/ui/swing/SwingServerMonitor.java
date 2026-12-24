package com.jlshell.ui.swing;

import com.jlshell.ui.model.ServerMonitorSnapshot;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.idea.IdeaComponentPopup;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Path2D;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Native tool-window content. Sampling remains in the session controller; no FX surface is created. */
final class SwingServerMonitor extends JPanel implements AutoCloseable {
    private final I18nService i18n;
    private final JLabel host = new JLabel(), state = new JLabel();
    private final Map<String, Metric> metrics = new LinkedHashMap<>();
    private final Function<String, CompletableFuture<String>> query;
    private final JPanel summary = new JPanel(new BorderLayout(8, 0));
    private final MonitorDetailView detailView;
    private final IdeaComponentPopup details;
    private final MonitorProcesses processes;
    private boolean rankingBusy;
    private ServerMonitorSnapshot latest;
    private java.util.function.Consumer<String> systemChanged = os -> {};
    private final Timer detailTimer;
    private String detailType;
    private long sample = -1, request;
    private boolean closed, inFlight;
    private boolean disconnected;
    private int warningThreshold = 75, dangerThreshold = 90;
    private Runnable unbind = () -> {};

    /** Immutable samples arrive from the controller and are rendered on EDT. */
    static java.util.function.Supplier<SwingServerMonitor> prepare(com.jlshell.ui.view.TerminalWorkspaceView source, I18nService i18n) {
        return prepare(source, i18n, os -> {});
    }

    static java.util.function.Supplier<SwingServerMonitor> prepare(com.jlshell.ui.view.TerminalWorkspaceView source,
            I18nService i18n, java.util.function.Consumer<String> systemChanged) {
        return () -> {
            SwingServerMonitor panel = new SwingServerMonitor(i18n, source::queryMonitorDetail);
            panel.warningThreshold = source.monitorWarningThreshold();
            panel.dangerThreshold = source.monitorDangerThreshold();
            var subscription = source.monitorSnapshotProperty().subscribe(value -> SwingUtilities.invokeLater(() -> panel.accept(value)));
            panel.unbind = subscription::close;
            panel.systemChanged = systemChanged;
            panel.accept(source.monitorSnapshotProperty().get());
            return panel;
        };
    }

    SwingServerMonitor(I18nService i18n, Function<String, CompletableFuture<String>> query) {
        super(new BorderLayout(0, 4));
        this.i18n = i18n;
        this.query = query;
        setName("monitor.native");
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(1, 8, 2, 8));
        summary.setOpaque(false);
        host.setName("monitor.host");
        host.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        host.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) { showDetails("os", i18n.get("sysinfo.os"), host); }
        });
        state.setName("monitor.state");
        host.setFont(host.getFont().deriveFont(Font.PLAIN));
        state.setFont(state.getFont().deriveFont(Font.PLAIN));
        secondary(state);
        summary.add(host, BorderLayout.CENTER);
        JPanel statusLine = new JPanel(new BorderLayout(6, 0));
        statusLine.setOpaque(false);
        JLabel info = new JLabel(new WorkbenchIcon(WorkbenchIcon.Kind.INFO));
        info.setName("monitor.info");
        info.setToolTipText(i18n.get("monitor.interval"));
        info.getAccessibleContext().setAccessibleName(i18n.get("monitor.interval"));
        statusLine.add(state, BorderLayout.CENTER);
        statusLine.add(info, BorderLayout.EAST);
        summary.add(statusLine, BorderLayout.EAST);
        restoreSummary();
        JPanel grid = new MetricGrid();
        grid.setOpaque(false);
        JScrollPane viewport = new JScrollPane(grid);
        viewport.setOpaque(false);
        viewport.getViewport().setOpaque(false);
        viewport.setBorder(BorderFactory.createEmptyBorder());
        viewport.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        viewport.getVerticalScrollBar().setUnitIncrement(16);
        add(viewport);
        processes = new MonitorProcesses(i18n, this::refreshRanking);
        processes.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && processes.isShowing())
                SwingUtilities.invokeLater(this::refreshRanking);
        });
        for (String type : new String[]{"cpu", "mem", "ip", "disk"}) {
            Metric metric = new Metric(type, i18n.get("sysinfo." + (type.equals("ip") ? "network" : type)));
            metrics.put(type, metric);
            grid.add(metric);
        }
        host.setText(i18n.get("monitor.waiting"));
        state.setText("");
        detailView = new MonitorDetailView(i18n, this::closeDetails);
        details = new IdeaComponentPopup(detailView, this::cancelDetails);
        details.setName("monitor.details");
        detailTimer = new Timer(3000, e -> refreshDetails());
    }

    private static void secondary(JLabel label) {
        label.putClientProperty("JLShell.secondaryForeground", true);
        label.setForeground(SwingTheme.color("secondary"));
    }

    void accept(ServerMonitorSnapshot value) {
        if (closed || value == null) return;
        if (value.failure() == null && (latest == null || latest.failure() != null
                || !java.util.Objects.equals(value.os(), latest.os()))) systemChanged.accept(value.os());
        host.setText(value.host() + "  ·  " + value.os());
        host.setToolTipText(value.address() + " · " + value.networkInterface() + " · " + value.kernel());
        state.setText(disconnected ? i18n.get("monitor.disconnected") : value.failure() == null
                ? value.clock() : i18n.get("monitor.stale"));
        state.setToolTipText(value.failure());
        boolean next = value.sample() != sample && value.failure() == null;
        metrics.get("cpu").accept(value.cpu(), next);
        metrics.get("mem").accept(value.memory(), next);
        metrics.get("ip").accept(value.network(), next);
        metrics.get("disk").accept(value.disk(), next);
        sample = value.sample();
        latest = value;
        if (detailType != null) updateDetailSample();
        if (next) refreshRanking();
    }

    @Override public void doLayout() {
        int height = getHeight() - (summary.getParent() == this ? summary.getPreferredSize().height + 4 : 0);
        int width = getWidth() - getInsets().left - getInsets().right;
        boolean narrow = width < 800;
        int minimum = width >= 800 ? 290 : width >= 420 ? 380 : 480;
        boolean expanded = width >= 256 && height >= minimum;
        if (expanded) {
            processes.setNarrow(narrow);
            int rankingHeight = narrow ? Math.clamp(height * 39 / 100, 172, 308) : Math.min(280, height / 2);
            processes.setPreferredSize(new Dimension(0, rankingHeight));
        }
        if (expanded && processes.getParent() == null) add(processes, BorderLayout.SOUTH);
        if (!expanded && processes.getParent() == this) remove(processes);
        super.doLayout();
    }

    private void refreshRanking() {
        if (closed || disconnected || rankingBusy || !processes.isShowing() || latest == null) return;
        rankingBusy = true;
        String type = processes.metric();
        CompletableFuture<String> response;
        try { response = query.apply(type); }
        catch (RuntimeException error) { response = CompletableFuture.failedFuture(error); }
        response.whenComplete((text, error) -> SwingUtilities.invokeLater(() -> {
            rankingBusy = false;
            if (closed || disconnected || !processes.isShowing()) return;
            if (!processes.metric().equals(type)) { refreshRanking(); return; }
            if (error != null || text == null) processes.clear(i18n.get("monitor.stale"));
            else processes.updateRows(text);
        }));
    }

    void disconnected() {
        disconnected = true;
        processes.disconnected();
        state.setText(i18n.get("monitor.disconnected"));
        closeDetails();
        metrics.values().forEach(metric -> metric.setEnabled(false));
    }

    private void showDetails(String type, String title, JComponent anchor) {
        if (closed || disconnected || !anchor.isShowing()) return;
        boolean toggling = details.isShowing() && type.equals(detailType);
        closeDetails();
        if (toggling) return;
        detailType = type;
        SwingTheme.update(detailView);
        detailView.reset(type, title, host.getText(), warningThreshold, dangerThreshold);
        updateDetailSample();
        GraphicsConfiguration graphics = anchor.getGraphicsConfiguration();
        Rectangle screen = graphics.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(graphics);
        int width = Math.min(652, screen.width - insets.left - insets.right - 38);
        int height = Math.min(switch (type) {
            case "cpu", "mem" -> 434;
            case "os" -> 272;
            default -> 404;
        }, screen.height - insets.top - insets.bottom - 38);
        detailView.setPreferredSize(new Dimension(width, height));
        details.show(anchor, 0, -height - 14);
        refreshDetails();
        if ("cpu".equals(type) || "mem".equals(type)) detailTimer.start();
    }

    private void refreshDetails() {
        if (closed || inFlight || detailType == null) return;
        inFlight = true;
        long current = ++request;
        String type = detailType;
        CompletableFuture<String> response;
        try { response = query.apply(type); }
        catch (RuntimeException error) { response = CompletableFuture.failedFuture(error); }
        response.thenApplyAsync(text -> MonitorDetailData.parse(type, text))
                .whenComplete((data, error) -> SwingUtilities.invokeLater(() -> {
                    if (closed || request != current) return;
                    inFlight = false;
                    if (!details.isShowing()) return;
                    if (error != null) detailView.failed();
                    else {
                        detailView.update(data);
                        updateDetailSample();
                    }
                }));
    }

    private void updateDetailSample() {
        var metric = metrics.get(detailType);
        detailView.updateSample(latest, metric == null ? List.of() : List.copyOf(metric.history));
    }

    private void closeDetails() { details.close(); }

    private void cancelDetails() {
        request++;
        inFlight = false;
        detailType = null;
        detailTimer.stop();
    }

    JComponent summary() { return summary; }

    JComponent detailContent() { return detailView; }

    void restoreSummary() {
        if (summary.getParent() != this) add(summary, BorderLayout.NORTH);
    }

    public void close() { closed = true; closeDetails(); unbind.run(); }

    private final class Metric extends JButton {
        private final String type;
        private final JLabel title, value = new JLabel("—"), detail = new JLabel("—");
        private final ArrayDeque<Double> history = new ArrayDeque<>();
        private int percent = -1;
        private boolean compact;
        private ServerMonitorSnapshot.Resource lastResource;

        void layoutForHeight(int height) {
            boolean compact = height < 100;
            boolean chart = height >= 56;
            Font font = UIManager.getFont("defaultFont");
            Font selectedFont = font.deriveFont(Font.PLAIN, font.getSize2D() + (compact ? 0 : type.equals("ip") ? 1 : 9));
            Font titleFont = font.deriveFont(Font.BOLD);
            Font detailFont = font.deriveFont(Font.PLAIN);
            int bottom = compact ? 3 : 8;
            if (this.compact == compact && chart == (trend.getParent() == this)
                    && value.getFont().equals(selectedFont) && title.getFont().equals(titleFont)
                    && detail.getFont().equals(detailFont) && getInsets().bottom == bottom) return;
            this.compact = compact;
            putClientProperty("monitor.chartsVisible", chart);
            removeAll();
            figures.removeAll();
            setBorder(BorderFactory.createEmptyBorder(compact ? 3 : 8, 10, bottom, 10));
            value.setFont(selectedFont);
            title.setFont(titleFont);
            detail.setFont(detailFont);
            if (compact) {
                setLayout(new GridBagLayout());
                GridBagConstraints c = new GridBagConstraints();
                c.gridy = 0;
                c.anchor = GridBagConstraints.BASELINE_LEADING;
                c.insets = new Insets(0, 0, 0, 8);
                add(title, c);
                c.gridx = 1;
                c.insets = new Insets(0, 0, 0, 10);
                add(value, c);
                c.gridx = 2;
                c.weightx = 1;
                c.fill = GridBagConstraints.HORIZONTAL;
                c.insets = new Insets(0, 0, 0, 0);
                add(detail, c);
                if (chart) {
                    c.gridx = 0;
                    c.gridy = 1;
                    c.gridwidth = 3;
                    c.weighty = 1;
                    c.fill = GridBagConstraints.BOTH;
                    c.anchor = GridBagConstraints.CENTER;
                    add(trend, c);
                }
            } else {
                setLayout(new BorderLayout(0, 4));
                figures.add(title, BorderLayout.WEST);
                figures.add(value, BorderLayout.EAST);
                figures.add(detail, BorderLayout.SOUTH);
                add(figures, BorderLayout.NORTH);
                add(trend, BorderLayout.CENTER);
            }
        }
        private final JPanel figures = new JPanel(new BorderLayout(6, 3)) {
            @Override public Dimension getPreferredSize() {
                var size = super.getPreferredSize();
                Font large = UIManager.getFont("defaultFont").deriveFont(Font.PLAIN, detail.getFont().getSize2D() + 9);
                size.height = getFontMetrics(large).getHeight() + detail.getPreferredSize().height + 3;
                return size;
            }
        };
        private final JComponent trend = new JComponent() {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                try { paintTrend(g, getWidth(), getHeight()); }
                finally { g.dispose(); }
            }
        };
        Metric(String type, String name) {
            this.type = type;
            setName("monitor." + type);
            setLayout(new BorderLayout(0, 6));
            setBorder(BorderFactory.createEmptyBorder(10, 12, 24, 12));
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            title = new JLabel(name);
            secondary(title);
            secondary(detail);
            value.setFont(value.getFont().deriveFont(Font.BOLD, type.equals("ip") ? 16f : 24f));
            figures.setOpaque(false);
            trend.setName("monitor." + type + ".trend");
            layoutForHeight(100);
            setToolTipText(i18n.get("terminal.statusBar.details"));
            getAccessibleContext().setAccessibleName(name);
            addActionListener(e -> showDetails(type, title.getText(), this));
        }
        void accept(ServerMonitorSnapshot.Resource resource, boolean next) {
            // The clock ticks more often than samples arrive. Keep the graph still
            // until the metric changes or we have another point to plot.
            if (!next && resource.equals(lastResource)) return;
            lastResource = resource;
            value.setText(resource.value());
            detail.setText(resource.detail());
            detail.setToolTipText(resource.detail());
            setToolTipText(title.getText() + "  " + resource.value() + "  ·  " + resource.detail());
            percent = resource.percent();
            getAccessibleContext().setAccessibleDescription(resource.value() + " · " + resource.detail());
            if (next && resource.activity() >= 0) {
                history.addLast(resource.activity());
                while (history.size() > 45) history.removeFirst();
            }
            repaint();
        }
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color base = UIManager.getColor("JLShell.formRaised");
                boolean glass = WorkbenchGlass.transparency(this) > 0;
                g.setColor(glass ? WorkbenchGlass.tint(base, 65) : base);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                if (getModel().isRollover() || hasFocus()) {
                    g.setColor(UIManager.getColor("JLShell.formHoverBorder"));
                    g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
                } else if (glass) {
                    g.setColor(WorkbenchGlass.tint(UIManager.getColor("Label.foreground"), 88));
                    g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
                }
            } finally { g.dispose(); }
            super.paintComponent(graphics);
        }

        private String amount(double number) {
            if (!type.equals("ip")) return Math.round(number) + "%";
            return number >= 1048576 ? String.format("%.1f MB/s", number / 1048576)
                    : number >= 1024 ? Math.round(number / 1024) + " KB/s" : Math.round(number) + " B/s";
        }

        private void paintTrend(Graphics2D g, int width, int height) {
            if (width < 4 || height < 4) return;
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setFont(detail.getFont());
            var fm = g.getFontMetrics();
            int row = fm.getHeight() + 4;
            int top = 4, bottom = height - 3;
            g.setColor(detail.getForeground());
            if (height >= 3 * row && lastResource != null && lastResource.extra() != null && !lastResource.extra().isBlank()) {
                String line = type.equals("ip") ? i18n.get("monitor.combined") + " · " + lastResource.extra() : lastResource.extra();
                String extra = SwingUtilities.layoutCompoundLabel(fm, line, null, CENTER, LEFT, CENTER, RIGHT,
                        new Rectangle(0, 0, width, row), new Rectangle(), new Rectangle(), 0);
                g.drawString(extra, 0, fm.getAscent());
                top += row;
            }
            if (history.size() < 2) {
                g.drawLine(0, bottom, width, bottom);
                return;
            }
            var stats = history.stream().mapToDouble(Double::doubleValue).summaryStatistics();
            if (bottom - top >= 3 * row) {
                String avg = i18n.get("monitor.history.avg") + " " + amount(stats.getAverage());
                String peak = i18n.get("monitor.history.peak") + " " + amount(stats.getMax());
                int right = width - fm.stringWidth(peak);
                g.drawString(avg, 0, bottom - fm.getDescent());
                if (right > fm.stringWidth(avg) + 6) g.drawString(peak, right, bottom - fm.getDescent());
                bottom -= row;
            }
            Color accent = percent >= dangerThreshold ? new Color(0xd45d62)
                    : percent >= warningThreshold ? SwingTheme.color("yellow") : UIManager.getColor("Component.focusColor");
            if (accent == null) accent = detail.getForeground();
            g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 32));
            for (int n = 0; n <= 4; n++) {
                int y = top + (bottom - top) * n / 4;
                g.drawLine(0, y, width, y);
            }
            double max = type.equals("ip") ? Math.max(1024, stats.getMax()) : 100;
            Path2D line = new Path2D.Double();
            int i = 0;
            for (double point : history) {
                double x = (width - 1.0) * i / (history.size() - 1);
                double y = bottom - Math.clamp(point / max, 0, 1) * (bottom - top);
                if (i++ == 0) line.moveTo(x, y); else line.lineTo(x, y);
            }
            g.setColor(accent);
            g.setStroke(new BasicStroke(1.5f));
            g.draw(line);
            line.lineTo(width - 1, bottom);
            line.lineTo(0, bottom);
            g.setPaint(new GradientPaint(0, top, new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 72),
                    0, bottom, new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 10)));
            g.fill(line);
        }
    }

    private static final class MetricGrid extends JPanel implements Scrollable {
        MetricGrid() { super(new ResponsiveGrid()); }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return getParent() != null && getParent().getHeight() >= getPreferredSize().height; }
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 16; }
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) { return Math.max(16, visible.height - 16); }
    }

    /** Column count depends on the viewport, with equal-width tiles and no horizontal scrolling. */
    private static final class ResponsiveGrid implements LayoutManager {
        public void addLayoutComponent(String name, Component component) {}
        public void removeLayoutComponent(Component component) {}
        private int columns(Container parent) {
            int width = parent.getParent() instanceof JViewport viewport ? viewport.getExtentSize().width : parent.getWidth();
            return width <= 0 || width >= 800 ? 4 : width >= 420 ? 2 : 1;
        }
        private int minimumRowHeight(Container parent) { return Math.max(26, parent.getFontMetrics(parent.getFont()).getHeight() + 8); }
        public Dimension preferredLayoutSize(Container parent) {
            int rows = (parent.getComponentCount() + columns(parent) - 1) / columns(parent);
            return new Dimension(800, rows * minimumRowHeight(parent) + (rows - 1) * 8);
        }
        public Dimension minimumLayoutSize(Container parent) { return new Dimension(180, minimumRowHeight(parent)); }
        public void layoutContainer(Container parent) {
            int cols = columns(parent), rows = (parent.getComponentCount() + cols - 1) / cols;
            int width = Math.max(0, (parent.getWidth() - (cols - 1) * 8) / cols);
            int height = Math.max(0, (parent.getHeight() - (rows - 1) * 8) / rows);
            for (int i = 0; i < parent.getComponentCount(); i++) {
                Component child = parent.getComponent(i);
                if (child instanceof SwingServerMonitor.Metric metric) metric.layoutForHeight(height);
                child.setBounds((i % cols) * (width + 8), (i / cols) * (height + 8), width, height);
            }
        }
    }
}
