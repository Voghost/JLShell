package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import java.awt.*;
import java.util.ArrayList;
import java.util.Locale;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

/** Live, bounded process ranking for the expanded monitor. */
final class MonitorProcesses extends JPanel {
    private final I18nService i18n;
    private final JLabel counts = new JLabel(), system = new JLabel();
    private final JComboBox<String> sort;
    private final DefaultTableModel rows;
    private final JTable table;
    private final JPanel stats = new JPanel(new BorderLayout(12, 1));
    private final JPanel bar = new JPanel(new BorderLayout(8, 2));
    private final JLabel swap = new JLabel();
    private final java.util.List<javax.swing.table.TableColumn> columns = new ArrayList<>();
    private boolean narrow;

    MonitorProcesses(I18nService i18n, Runnable reload) {
        super(new BorderLayout(8, 3));
        this.i18n = i18n;
        setName("monitor.ranking");
        setOpaque(false);

        bar.setOpaque(false);
        sort = new JComboBox<>(new String[]{"Top 10 · CPU", "Top 10 · RSS"});
        sort.setToolTipText(i18n.get("monitor.rankHint"));
        sort.addActionListener(e -> { clear(i18n.get("monitor.loading")); reload.run(); });
        counts.setText(i18n.get("monitor.loading"));
        system.setForeground(SwingTheme.color("secondary"));
        system.putClientProperty("JLShell.secondaryForeground", true);
        bar.add(sort, BorderLayout.WEST);
        bar.add(counts);
        stats.setOpaque(false);
        stats.add(system, BorderLayout.CENTER);
        swap.setForeground(SwingTheme.color("secondary"));
        swap.putClientProperty("JLShell.secondaryForeground", true);
        stats.add(swap, BorderLayout.EAST);
        bar.add(stats, BorderLayout.EAST);
        add(bar, BorderLayout.NORTH);
        String[] headers = {i18n.get("sysinfo.process.command"), "PID", i18n.get("sysinfo.process.user"),
                i18n.get("monitor.processState"), "CPU %", i18n.get("sysinfo.process.memoryPercent"),
                i18n.get("monitor.residentMemory"), i18n.get("monitor.elapsed")};
        rows = new DefaultTableModel(headers, 0) {
            @Override public boolean isCellEditable(int row, int col) { return false; }
        };
        table = new JTable(rows) {
            @Override public String getToolTipText(java.awt.event.MouseEvent event) {
                int r = rowAtPoint(event.getPoint());
                if (r < 0) return null;
                var hint = new java.util.StringJoiner("  ·  ");
                for (int c : new int[]{0, 1, 2, 3, 5, 7})
                    hint.add(rows.getColumnName(c) + " " + rows.getValueAt(r, c));
                return hint.toString();
            }
        };
        table.setToolTipText("");
        table.setName("monitor.ranking.rows");
        table.setShowGrid(false);
        table.setOpaque(false);
        table.setRowHeight(Math.max(21, table.getFontMetrics(table.getFont()).getHeight() + 4));
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setOpaque(false);
        table.setFillsViewportHeight(true);
        int[] widths = {216, 70, 112, 78, 82, 82, 114, 124};
        for (int i = 0; i < widths.length; i++) {
            var column = table.getColumnModel().getColumn(i);
            columns.add(column);
            column.setPreferredWidth(widths[i]);
            if (i == 1) column.setMinWidth(54);
            if (i == 4) column.setMinWidth(52);
            if (i == 6) column.setMinWidth(78);
            var cell = new DefaultTableCellRenderer();
            cell.putClientProperty("html.disable", true);
            cell.setHorizontalAlignment(i >= 4 ? SwingConstants.RIGHT : SwingConstants.LEFT);
            column.setCellRenderer(cell);
            var header = new DefaultTableCellRenderer();
            header.setHorizontalAlignment(cell.getHorizontalAlignment());
            header.setOpaque(false);
            header.setBorder(BorderFactory.createEmptyBorder(3, 2, 3, 2));
            header.setForeground(SwingTheme.color("secondary"));
            column.setHeaderRenderer(header);
        }
        var scroll = new JScrollPane(table, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setColumnHeaderView(table.getTableHeader());
        scroll.getColumnHeader().setOpaque(false);
        add(scroll);
    }

    void setNarrow(boolean narrow) {
        if (this.narrow == narrow) return;
        this.narrow = narrow;
        bar.remove(counts);
        bar.remove(stats);
        stats.remove(swap);
        stats.add(swap, narrow ? BorderLayout.SOUTH : BorderLayout.EAST);
        bar.add(stats, narrow ? BorderLayout.CENTER : BorderLayout.EAST);
        bar.add(counts, narrow ? BorderLayout.SOUTH : BorderLayout.CENTER);
        for (var column : columns) table.removeColumn(column);
        int[] visible = narrow ? new int[]{0, 1, 4, 6} : new int[]{0, 1, 2, 3, 4, 5, 6, 7};
        for (int i : visible) {
            var column = columns.get(i);
            column.setHeaderValue(narrow && i == 6 ? "RSS" : rows.getColumnName(i));
            table.addColumn(column);
        }
        table.revalidate();
    }

    void disconnected() { sort.setEnabled(false); }

    String metric() { return sort.getSelectedIndex() == 0 ? "topCpu" : "topRss"; }

    void clear(String message) {
        rows.setRowCount(0);
        counts.setText(message);
        counts.setToolTipText(null);
        system.setText("");
        system.setToolTipText(null);
        swap.setToolTipText(null);
        swap.setText("");
    }

    private static String size(String kib) {
        double n = Double.parseDouble(kib);
        return n >= 1048576 ? String.format(Locale.ROOT, "%.1f GB", n / 1048576)
                : n >= 1024 ? String.format(Locale.ROOT, "%.1f MB", n / 1024) : kib + " KB";
    }

    void updateRows(String output) {
        var data = new ArrayList<String[]>();
        String loadText = "", swapText = "";
        String summary = "";
        for (String line : output.lines().toList()) {
            String[] f = line.strip().split("\\s+", 8);
            if (f.length == 6 && f[0].equals("counts")) {
                summary = i18n.get("monitor.processCounts", f[1], f[2], f[3], f[4], f[5]);
            } else if (f.length == 4 && f[0].equals("load")) {
                loadText = "Load  " + f[1] + " / " + f[2] + " / " + f[3];
            } else if (f.length == 3 && f[0].equals("swap") && f[1].matches("[0-9]+") && f[2].matches("[0-9]+")) {
                swapText = "Swap  " + size(f[1]) + " / " + size(f[2]);
            } else if (f.length == 8 && f[0].matches("[0-9]+") && f[4].matches("[0-9]+") && data.size() < 10) {
                data.add(new String[]{f[7], f[0], f[1], f[5], f[2], f[3], size(f[4]), f[6]});
            }
        }
        counts.setText(data.isEmpty() ? i18n.get("sysinfo.process.noData") : summary);
        counts.setToolTipText(counts.getText());
        system.setText(loadText);
        system.setToolTipText(i18n.get("monitor.loadIntervals") + " · " + loadText);
        swap.setText(swapText);
        swap.setToolTipText(swapText);
        if (rows.getRowCount() != data.size()) rows.setRowCount(data.size());
        for (int i = 0; i < data.size(); i++) {
            String[] row = data.get(i);
            for (int j = 0; j < row.length; j++)
                if (!row[j].equals(rows.getValueAt(i, j))) rows.setValueAt(row[j], i, j);
        }
    }
}
