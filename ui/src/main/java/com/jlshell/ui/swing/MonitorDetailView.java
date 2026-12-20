package com.jlshell.ui.swing;

import com.jlshell.ui.model.ServerMonitorSnapshot;
import com.jlshell.ui.service.I18nService;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.text.NumberFormat;
import java.util.List;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

/** Structured monitor details. All content is created and updated on the EDT. */
final class MonitorDetailView extends JPanel {
    private final I18nService i18n;
    private final JLabel title = label(""), host = muted("");
    private final JPanel overview = new JPanel(new BorderLayout());
    private final JPanel details = new JPanel(new BorderLayout());
    private final JScrollPane scroll;
    private final NumberFormat number;
    private String type, server;
    private int warning, danger;
    private MonitorDetailData data;

    MonitorDetailView(I18nService i18n, Runnable close) {
        super(new BorderLayout(0, 8));
        this.i18n = i18n;
        number = NumberFormat.getNumberInstance(i18n.getLocale());
        number.setMaximumFractionDigits(1);
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 4));
        JPanel heading = new JPanel(new BorderLayout(0, 3));
        heading.setOpaque(false);
        heading.add(title, BorderLayout.NORTH);
        heading.add(host);
        JButton dismiss = new TabCloseButton(modifiers -> close.run());
        dismiss.setName("monitor.closeDetails");
        dismiss.setToolTipText(i18n.get("tab.close"));
        dismiss.getAccessibleContext().setAccessibleName(i18n.get("tab.close"));
        JPanel closeSlot = new JPanel(new BorderLayout());
        closeSlot.setOpaque(false);
        closeSlot.add(dismiss, BorderLayout.NORTH);
        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.add(heading);
        header.add(closeSlot, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        overview.setOpaque(false);
        details.setOpaque(false);
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setOpaque(false);
        content.add(overview, BorderLayout.NORTH);
        content.add(details);
        JPanel topAligned = new WidthTrackingPanel();
        topAligned.setOpaque(false);
        topAligned.add(content, BorderLayout.NORTH);
        scroll = new JScrollPane(topAligned);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        add(scroll);
    }

    void reset(String type, String caption, String server, int warning, int danger) {
        this.type = type;
        this.server = server;
        this.warning = warning;
        this.danger = danger;
        title.setText(caption);
        host.setText(server);
        overview.removeAll();
        data = null;
        setDetails(muted(i18n.get("monitor.loading")));
        scroll.getVerticalScrollBar().setValue(0);
    }

    void failed() {
        if (data == null) setDetails(muted(i18n.get("monitor.failed")));
        else host.setText(server + "  ·  " + i18n.get("monitor.stale"));
    }

    void update(MonitorDetailData next) {
        host.setText(server);
        if (next.equals(data)) return;
        data = next;
        JComponent content = switch (next) {
            case MonitorDetailData.Cpu cpu -> processor(cpu);
            case MonitorDetailData.Memory memory -> processes("sysinfo.topMemoryProcesses", memory.processes());
            case MonitorDetailData.Network network -> network(network);
            case MonitorDetailData.Storage storage -> mounts(storage.mounts());
            case MonitorDetailData.SystemInfo system -> system(system);
        };
        setDetails(content);
    }

    void updateSample(ServerMonitorSnapshot snapshot, List<Double> history) {
        if (snapshot == null || "os".equals(type)) return;
        if ("disk".equals(type)) {
            updateStorageOverview(snapshot.disk());
            return;
        }
        Color accent = UIManager.getColor("Component.focusColor");
        JPanel cards = new JPanel(new GridLayout(1, 2, 8, 0));
        cards.setOpaque(false);
        switch (type) {
            case "cpu" -> {
                var cpu = data instanceof MonitorDetailData.Cpu current ? current : null;
                var usage = snapshot.cpu();
                Color color = usageColor(usage.percent(), warning, danger, accent);
                cards.add(card("sysinfo.currentUsage", usage.value(), null, new Chart(history, 100, usage.percent(), color)));
                String load = cpu == null || cpu.load().isEmpty() ? "—" : String.join("  /  ", cpu.load());
                cards.add(card("monitor.loadAverage", load, i18n.get("monitor.loadIntervals"), null));
            }
            case "mem" -> {
                var memory = data instanceof MonitorDetailData.Memory current ? current : null;
                var usage = snapshot.memory();
                var physical = memory == null ? null : memory.physical();
                int percent = physical != null && physical.percent() >= 0 ? physical.percent() : usage.percent();
                String used = physical != null && physical.used() >= 0 ? capacity(physical.used(), physical.total()) : usage.detail();
                String available = physical != null && physical.available() >= 0
                        ? i18n.get("monitor.available", bytes(physical.available())) : null;
                cards.add(card("sysinfo.mem", percent >= 0 ? percent + "%" : usage.value(), used, available,
                        new Chart(List.of(), 100, percent, usageColor(percent, warning, danger, accent))));
                var swap = memory == null ? null : memory.swap();
                boolean configured = swap != null && swap.total() > 0;
                int swapPercent = configured ? swap.percent() : -1;
                String swapUsage = configured ? capacity(swap.used(), swap.total())
                        : swap != null && swap.total() == 0 ? i18n.get("monitor.swapOff") : null;
                cards.add(card("monitor.swap", swapPercent >= 0 ? swapPercent + "%" : "—", swapUsage,
                        new Chart(List.of(), 100, swapPercent, usageColor(swapPercent, warning, danger, accent))));
            }
            case "ip" -> {
                var rate = snapshot.network();
                cards.add(card("monitor.downloadRate", rate.value().replaceFirst("^↓\\s*", ""), snapshot.networkInterface(), null));
                cards.add(card("monitor.uploadRate", rate.detail().replaceFirst("^↑\\s*", ""), null, null));
            }
            default -> { return; }
        }
        overview.removeAll();
        overview.add(cards);
        if ("ip".equals(type) && history.size() > 1) {
            var trend = new JPanel(new BorderLayout(0, 4));
            trend.setOpaque(false);
            trend.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            trend.add(muted(i18n.get("monitor.networkTrend")), BorderLayout.NORTH);
            double max = Math.max(1024, history.stream().mapToDouble(Double::doubleValue).max().orElse(1024));
            trend.add(new Chart(history, max, -1, accent));
            overview.add(trend, BorderLayout.SOUTH);
        }
        overview.revalidate();
        overview.repaint();
    }

    private JPanel card(String titleKey, String value, String description, JComponent chart) {
        return card(titleKey, value, description, null, chart);
    }

    private JPanel card(String titleKey, String value, String description, String secondary, JComponent chart) {
        var card = new IslandPanel(new BorderLayout(0, 4), "canvas");
        card.setBorder(BorderFactory.createEmptyBorder(7, 10, 7, 10));
        JPanel heading = new JPanel(new BorderLayout(6, 0));
        heading.setOpaque(false);
        heading.add(muted(i18n.get(titleKey)), BorderLayout.WEST);
        JLabel figure = label(value);
        figure.setHorizontalAlignment(SwingConstants.RIGHT);
        figure.setFont(figure.getFont().deriveFont(Font.BOLD, figure.getFont().getSize2D() + 6));
        heading.add(figure);
        card.add(heading, BorderLayout.NORTH);
        if (description != null || secondary != null) {
            JPanel values = stack(3);
            if (description != null) append(values, muted(description));
            if (secondary != null) append(values, muted(secondary));
            card.add(values);
        }
        if (chart != null) card.add(chart, BorderLayout.SOUTH);
        return card;
    }

    private void updateStorageOverview(ServerMonitorSnapshot.Resource disk) {
        String count = data instanceof MonitorDetailData.Storage storage
                ? i18n.get("monitor.mountCount", storage.mounts().size()) : "";
        var strip = new IslandPanel(new BorderLayout(10, 0), "canvas");
        strip.setBorder(BorderFactory.createEmptyBorder(7, 10, 7, 10));
        var usage = label(i18n.get("monitor.rootUsage", disk.value()));
        usage.setFont(usage.getFont().deriveFont(Font.BOLD));
        usage.setForeground(usageColor(disk.percent(), warning, danger, UIManager.getColor("Label.foreground")));
        strip.add(usage, BorderLayout.WEST);
        strip.add(muted(disk.detail()));
        if (!count.isEmpty()) strip.add(muted(count), BorderLayout.EAST);
        overview.removeAll();
        overview.add(strip);
        overview.revalidate();
        overview.repaint();
    }

    private JComponent processor(MonitorDetailData.Cpu cpu) {
        JPanel body = stack(6);
        var processor = new java.util.ArrayList<String>();
        if (cpu.cores() != null) processor.add(i18n.get("monitor.logicalCores", cpu.cores()));
        if (cpu.architecture() != null) processor.add(cpu.architecture());
        if (cpu.model() != null || !processor.isEmpty())
            append(body, row(show(cpu.model()), String.join("  ·  ", processor), ""));
        append(body, processes("sysinfo.topCpuProcesses", cpu.processes()));
        return body;
    }

    private JComponent processes(String key, List<MonitorDetailData.Process> rows) {
        if (rows.isEmpty()) return section(key, muted(i18n.get("sysinfo.process.noData")));
        String[] headers = {i18n.get("sysinfo.process.pid"), i18n.get("sysinfo.process.user"), "CPU %",
                i18n.get("sysinfo.process.memoryPercent"), i18n.get("monitor.residentMemory"), i18n.get("sysinfo.process.command")};
        var model = new DefaultTableModel(headers, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (var row : rows) model.addRow(new String[]{row.pid(), row.user(), percent(row.cpu()), percent(row.memory()),
                bytes(row.resident()), row.command()});
        var table = detailTable("monitor.processes", model, 58, 75, 62, 62, 80, 230);
        table.setDefaultRenderer(Object.class, new DetailCell(true, 2, 4));
        table.setToolTipText(i18n.get("sysinfo.process.copyHint"));
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                if (row < 0 || table.columnAtPoint(event.getPoint()) != 0) return;
                String pid = String.valueOf(table.getValueAt(row, 0));
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(pid), null);
                table.setToolTipText(i18n.get("sysinfo.process.copied"));
            }
        });
        return section(key, tablePanel(table));
    }

    private JPanel network(MonitorDetailData.Network network) {
        JPanel result = stack(12);
        JPanel interfaces = stack(4);
        for (var item : network.interfaces()) {
            String state = switch (item.state()) {
                case "UP" -> i18n.get("monitor.interfaceUp");
                case "DOWN" -> i18n.get("monitor.interfaceDown");
                default -> "";
            };
            JPanel row = row(item.name(), state, "");
            if (item.addresses().isEmpty()) row.add(muted(i18n.get("monitor.noAddress")), BorderLayout.SOUTH);
            else {
                JPanel addresses = stack(2);
                item.addresses().forEach(address -> append(addresses, muted(address)));
                row.add(addresses, BorderLayout.SOUTH);
            }
            append(interfaces, row);
        }
        if (network.interfaces().isEmpty()) append(interfaces, muted(i18n.get("monitor.empty")));
        append(result, section("sysinfo.addresses", interfaces));
        JPanel routes = stack(4);
        for (var route : network.routes()) {
            String destination = List.of("default", "0.0.0.0", "::/0").contains(route.destination())
                    ? i18n.get("monitor.defaultRoute") : route.destination();
            append(routes, row(destination, route.device(), route.gateway().isBlank()
                    ? i18n.get("monitor.directRoute") : route.gateway()));
        }
        if (network.routes().isEmpty()) append(routes, muted(i18n.get("monitor.empty")));
        append(result, section("sysinfo.routes", routes));
        return result;
    }

    private JComponent mounts(List<MonitorDetailData.Mount> mounts) {
        if (mounts.isEmpty()) return muted(i18n.get("sysinfo.noStorageData"));
        String[] headers = {i18n.get("monitor.mounts"), i18n.get("monitor.mountSource"),
                i18n.get("sysinfo.availableTotal"), i18n.get("monitor.mountUsage")};
        var model = new DefaultTableModel(headers, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (var mount : mounts) {
            model.addRow(new Object[]{mount.path(), mount.source(), capacity(mount.available(), mount.total()), mount.percent()});
        }
        var table = detailTable("monitor.mounts", model, 195, 145, 143, 131);
        table.setDefaultRenderer(Object.class, new DetailCell(false, 2, 2));
        table.getColumnModel().getColumn(3).setCellRenderer(new MountUsageCell());
        return tablePanel(table);
    }

    private static JTable detailTable(String name, DefaultTableModel model, int... widths) {
        var table = new JTable(model);
        table.setName(name);
        table.setRowHeight(Math.max(22, table.getFontMetrics(table.getFont()).getHeight() + 5));
        table.setOpaque(false);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        var header = table.getTableHeader();
        header.setReorderingAllowed(false);
        header.setOpaque(false);
        // A normal opaque table header would leave a bright strip across the glass.
        var caption = new JLabel();
        caption.setFont(header.getFont().deriveFont(Font.BOLD));
        caption.setForeground(header.getForeground());
        caption.setBorder(BorderFactory.createCompoundBorder(
                SwingTheme.border(0, 0, 1, 0), BorderFactory.createEmptyBorder(4, 7, 4, 7)));
        header.setDefaultRenderer((grid, value, selected, focus, row, column) -> {
            caption.setText(String.valueOf(value));
            caption.setHorizontalAlignment(column >= 2 && column <= widths.length - 2
                    ? SwingConstants.RIGHT : SwingConstants.LEFT);
            return caption;
        });
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        return table;
    }

    private static JPanel tablePanel(JTable table) {
        JPanel grid = new JPanel(new BorderLayout());
        grid.setOpaque(false);
        grid.add(table.getTableHeader(), BorderLayout.NORTH);
        grid.add(table);
        return grid;
    }

    private static Color rowBackground(JTable table, boolean selected, int row) {
        if (selected) return table.getSelectionBackground();
        Color stripe = SwingTheme.color(row % 2 == 0 ? "canvas" : "popup");
        return MenuGlass.hasBackdrop(table) ? WorkbenchGlass.tint(stripe, 54) : stripe;
    }

    private static final class DetailCell extends DefaultTableCellRenderer {
        private final boolean process;
        private final int numberStart, numberEnd;

        DetailCell(boolean process, int numberStart, int numberEnd) {
            this.process = process;
            this.numberStart = numberStart;
            this.numberEnd = numberEnd;
            putClientProperty("html.disable", true);
        }

        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            setBorder(BorderFactory.createEmptyBorder(0, 7, 0, 7));
            setHorizontalAlignment(column >= numberStart && column <= numberEnd ? RIGHT : LEFT);
            setBackground(rowBackground(table, selected, row));
            setForeground(selected ? table.getSelectionForeground()
                    : process && column == 0 ? SwingTheme.color("formLink") : table.getForeground());
            setToolTipText(!process && column < 2 ? table.getColumnName(column) + " · " + value : null);
            return this;
        }
    }

    private final class MountUsageCell extends DefaultTableCellRenderer {
        private int percent;

        MountUsageCell() {
            setHorizontalAlignment(SwingConstants.RIGHT);
        }

        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            percent = (Integer) value;
            super.getTableCellRendererComponent(table, percent + "%", selected, focus, row, column);
            setBorder(BorderFactory.createEmptyBorder(0, 9, 0, 8));
            setBackground(rowBackground(table, selected, row));
            setForeground(selected ? table.getSelectionForeground() : table.getForeground());
            return this;
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Insets insets = getInsets();
            int width = getWidth() - insets.left - insets.right - getFontMetrics(getFont()).stringWidth("100%") - 8;
            if (width <= 0) return;
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int y = (getHeight() - 4) / 2;
                g.setColor(SwingTheme.color("formHoverBorder"));
                g.fillRoundRect(insets.left, y, width, 4, 4, 4);
                g.setColor(usageColor(percent, warning, danger, UIManager.getColor("Component.focusColor")));
                g.fillRoundRect(insets.left, y, width * percent / 100, 4, 4, 4);
            } finally { g.dispose(); }
        }
    }

    private JComponent system(MonitorDetailData.SystemInfo system) {
        JPanel rows = stack(4);
        String[][] labels = {{"Hostname", "sysinfo.hostname"}, {"Static hostname", "sysinfo.hostname"},
                {"Operating System", "sysinfo.os"}, {"Kernel", "sysinfo.kernel"},
                {"Architecture", "monitor.architecture"}, {"Virtualization", "monitor.virtualization"}};
        boolean hostname = false;
        for (String[] field : labels) {
            String value = system.fields().get(field[0]);
            if (value == null || hostname && "sysinfo.hostname".equals(field[1])) continue;
            if ("sysinfo.hostname".equals(field[1])) hostname = true;
            append(rows, row(i18n.get(field[1]), "", value));
        }
        if (rows.getComponentCount() == 0) append(rows, muted(i18n.get("monitor.empty")));
        return rows;
    }

    private void setDetails(JComponent body) {
        details.removeAll();
        details.add(body);
        details.revalidate();
        details.repaint();
    }

    private JPanel section(String key, JComponent content) {
        JPanel section = new JPanel(new BorderLayout(0, 6));
        section.setOpaque(false);
        JLabel heading = label(i18n.get(key));
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        section.add(heading, BorderLayout.NORTH);
        section.add(content);
        return section;
    }

    private static JPanel row(String title, String value, String caption) {
        JPanel row = new IslandPanel(new BorderLayout(12, 4), "canvas");
        row.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        row.add(label(title));
        if (!value.isBlank()) row.add(muted(value), BorderLayout.EAST);
        if (!caption.isBlank()) row.add(muted(caption), BorderLayout.SOUTH);
        return row;
    }

    private static JPanel stack(int gap) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.putClientProperty("gap", gap);
        return panel;
    }

    private static void append(JPanel stack, JComponent child) {
        int gap = (int) stack.getClientProperty("gap");
        if (stack.getComponentCount() > 0 && gap > 0) stack.add(Box.createVerticalStrut(gap));
        child.setAlignmentX(LEFT_ALIGNMENT);
        stack.add(child);
    }

    private static JLabel label(String text) {
        var label = new JLabel(text);
        label.putClientProperty("html.disable", true);
        return label;
    }

    private static JLabel muted(String text) {
        var label = label(text);
        label.setForeground(SwingTheme.color("secondary"));
        label.putClientProperty("JLShell.secondaryForeground", true);
        return label;
    }

    private static String show(String value) { return value == null || value.isBlank() ? "—" : value; }
    private String percent(double value) { return value < 0 ? "—" : number.format(value) + "%"; }
    private String capacity(long used, long total) { return bytes(used) + " / " + bytes(total); }
    private String bytes(long bytes) {
        if (bytes < 0) return "—";
        String[] units = {"B", "KB", "MB", "GB", "TB", "PB", "EB"};
        double amount = bytes;
        int unit = 0;
        while (amount >= 1024 && unit < units.length - 1) { amount /= 1024; unit++; }
        return number.format(amount) + " " + units[unit];
    }

    private static Color usageColor(int percent, int warning, int danger, Color accent) {
        return percent >= danger ? new Color(0xd45d62) : percent >= warning ? SwingTheme.color("yellow") : accent;
    }

    private static final class WidthTrackingPanel extends JPanel implements Scrollable {
        WidthTrackingPanel() { super(new BorderLayout()); }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 20; }
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(20, visible.height - 20);
        }
    }

    private static final class Chart extends JComponent {
        private final List<Double> samples;
        private final double max;
        private final int percent;
        private final Color color;

        Chart(List<Double> samples, double max, int percent, Color color) {
            this.samples = samples;
            this.max = max;
            this.percent = percent;
            this.color = color;
            setPreferredSize(new Dimension(0, samples.size() > 1 ? 25 : 6));
        }

        @Override protected void paintComponent(Graphics graphics) {
            if (getWidth() <= 0 || getHeight() <= 0) return;
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (samples.size() <= 1) {
                    g.setColor(SwingTheme.color("formHoverBorder"));
                    g.fillRoundRect(0, 1, getWidth(), 4, 4, 4);
                    if (percent > 0) {
                        g.setColor(color);
                        g.fillRoundRect(0, 1, getWidth() * percent / 100, 4, 4, 4);
                    }
                    return;
                }
                int bottom = getHeight() - 2;
                Path2D line = new Path2D.Double();
                for (int i = 0; i < samples.size(); i++) {
                    double x = 1 + (getWidth() - 2) * i / (double) (samples.size() - 1);
                    double y = bottom - (bottom - 2) * Math.clamp(samples.get(i) / max, 0, 1);
                    if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
                }
                var area = (Path2D) line.clone();
                area.lineTo(getWidth() - 1, bottom);
                area.lineTo(1, bottom);
                area.closePath();
                g.setPaint(new GradientPaint(0, 0, new Color(color.getRed(), color.getGreen(), color.getBlue(), 58),
                        0, getHeight(), new Color(color.getRed(), color.getGreen(), color.getBlue(), 8)));
                g.fill(area);
                g.setColor(color);
                g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(line);
            } finally { g.dispose(); }
        }
    }
}
