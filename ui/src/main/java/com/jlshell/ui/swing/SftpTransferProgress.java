package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.idea.IdeaComponentPopup;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongFunction;

/** The current batch and its per-file progress, updated on the EDT. */
final class SftpTransferProgress extends JButton implements AutoCloseable {
    record File(String name, long size, Path destination) {
        File(String name, long size) { this(name, size, null); }
    }
    enum State {
        QUEUED("sftp.progress.queued"), RUNNING("sftp.progress.running"), DONE("sftp.progress.done"),
        FAILED("sftp.progress.failed"), CANCELLED("sftp.cancelled"), SKIPPED("sftp.progress.skipped");

        final String label;
        State(String label) { this.label = label; }
    }
    private static final class Row {
        final String name;
        final Path destination;
        long size;
        long sent;
        State state = State.QUEUED;

        Row(File file) {
            name = file.name();
            destination = file.destination();
            size = Math.max(0, file.size());
        }
    }

    private final I18nService i18n;
    private final LongFunction<String> sizeText;
    private final List<Row> rows = new ArrayList<>();
    private final DetailsModel details = new DetailsModel();
    private final UUID historyId = UUID.randomUUID();
    private final Consumer<Throwable> openFolderError;
    private List<SftpDownloadHistory.Download> previousDownloads = List.of();
    private int completed;
    private double fraction;
    private long speed;
    private IdeaComponentPopup popup;

    SftpTransferProgress(I18nService i18n, LongFunction<String> sizeText, Consumer<Throwable> openFolderError) {
        this.openFolderError = openFolderError;
        this.i18n = i18n;
        this.sizeText = sizeText;
        setName("sftp.transferProgress");
        putClientProperty("JButton.buttonType", "toolBarButton");
        setPreferredSize(new Dimension(114, 27));
        setToolTipText(i18n.get("sftp.progress.details"));
        getAccessibleContext().setAccessibleName(getToolTipText());
        addActionListener(event -> showDetails());
        setVisible(false);
    }

    void begin(List<File> files) {
        close();
        rows.clear();
        previousDownloads = SftpDownloadHistory.recent().stream().filter(file -> file.browser().equals(historyId)).toList();
        files.forEach(file -> rows.add(new Row(file)));
        completed = 0;
        speed = 0;
        details.fireTableDataChanged();
        updateButton();
        setVisible(true);
    }

    void update(int index, long transferred, long total, long bytesPerSecond) {
        Row row = rows.get(index);
        row.state = State.RUNNING;
        row.size = Math.max(0, total);
        row.sent = Math.clamp(transferred, 0, row.size);
        speed = bytesPerSecond;
        changed(index);
    }

    void complete(int index) {
        Row row = rows.get(index);
        row.state = State.DONE;
        row.sent = row.size;
        if (row.destination != null) {
            SftpDownloadHistory.add(new SftpDownloadHistory.Download(historyId, row.name, row.destination, row.size));
        }
        completed++;
        changed(index);
    }

    void finish(boolean cancelled) {
        speed = 0;
        for (Row row : rows) {
            if (row.state == State.RUNNING) row.state = cancelled ? State.CANCELLED : State.FAILED;
            else if (row.state == State.QUEUED) row.state = cancelled ? State.CANCELLED : State.SKIPPED;
        }
        details.fireTableDataChanged();
        updateButton();
    }

    String summary(String action) {
        long transferred = rows.stream().mapToLong(row -> row.sent).sum();
        long total = rows.stream().mapToLong(row -> row.size).sum();
        return i18n.get("sftp.progress.summary", action, completed, rows.size(),
                sizeText.apply(transferred), sizeText.apply(total));
    }

    String rate() { return sizeText.apply(speed) + "/s"; }

    double fraction() { return fraction; }

    SftpDownloadLocation activeDownload() {
        return rows.stream().filter(row -> row.destination != null && (row.state == State.QUEUED || row.state == State.RUNNING))
                .findFirst().map(row -> new SftpDownloadLocation(row.destination, false)).orElse(null);
    }

    private SftpDownloadLocation locationAt(int index) {
        if (index < 0) return null;
        if (index >= rows.size()) {
            var download = previousDownloads.get(index - rows.size());
            return new SftpDownloadLocation(download.path(), true);
        }
        Row row = rows.get(index);
        return row.destination == null ? null : new SftpDownloadLocation(row.destination, row.state == State.DONE);
    }

    private int percentage() {
        return completed == rows.size() ? 100 : Math.min(99, (int) (fraction * 100));
    }

    private void changed(int index) {
        details.fireTableRowsUpdated(index, index);
        updateButton();
    }

    private void updateButton() {
        double total = rows.stream().mapToDouble(row -> row.size).sum();
        double sent = rows.stream().mapToDouble(row -> row.sent).sum();
        fraction = total > 0 ? sent / total : rows.isEmpty() ? 0 : completed / (double) rows.size();
        getAccessibleContext().setAccessibleDescription(percentage() + "%");
        repaint();
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            String percent = percentage() + "%";
            var metrics = g.getFontMetrics();
            int textX = getWidth() - metrics.stringWidth(percent) - 8;
            int trackWidth = Math.max(0, textX - 16);
            int trackY = (getHeight() - 5) / 2;
            g.setColor(Objects.requireNonNullElse(SwingTheme.color("formPressed"), Color.GRAY));
            g.fillRoundRect(8, trackY, trackWidth, 5, 5, 5);
            int fill = (int) Math.round(trackWidth * fraction);
            g.setColor(Objects.requireNonNullElse(UIManager.getColor("Component.focusColor"), getForeground()));
            g.fillRoundRect(8, trackY, fill, 5, 5, 5);
            g.setColor(getForeground());
            g.drawString(percent, textX, (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
        } finally {
            g.dispose();
        }
    }

    private void showDetails() {
        if (popup != null || rows.isEmpty()) {
            close();
            return;
        }
        JTable table = new JTable(details);
        table.setName("sftp.transferDetails");
        SftpDownloadLocation.installMenu(table, i18n.get("sftp.openDownloadFolder"), point -> {
            int row = table.rowAtPoint(point);
            if (row >= 0) table.setRowSelectionInterval(row, row);
            return locationAt(row);
        }, openFolderError);
        table.setRowHeight(Math.max(26, table.getFontMetrics(table.getFont()).getHeight() + 8));
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.getColumnModel().getColumn(0).setPreferredWidth(190);
        table.getColumnModel().getColumn(1).setPreferredWidth(145);
        table.getColumnModel().getColumn(2).setPreferredWidth(105);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            {
                putClientProperty("html.disable", true);
            }

            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focused, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, focused, row, column);
                var location = column == 0 ? locationAt(row) : null;
                setToolTipText(location == null ? Objects.toString(value, "") : location.file().toString());
                return this;
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setPreferredSize(new Dimension(495, table.getRowHeight() * Math.clamp(details.getRowCount(), 1, 8) + 30));
        popup = new IdeaComponentPopup(scroll, () -> {
            table.setModel(new javax.swing.table.DefaultTableModel());
            popup = null;
        });
        popup.show(this, getWidth() - scroll.getPreferredSize().width,
                -scroll.getPreferredSize().height - 14);
    }

    @Override public void close() {
        if (popup != null) popup.close();
    }

    private final class DetailsModel extends AbstractTableModel {
        @Override public int getRowCount() { return rows.size() + previousDownloads.size(); }
        @Override public int getColumnCount() { return 3; }
        @Override public String getColumnName(int column) {
            return i18n.get(switch (column) {
                case 0 -> "sftp.name";
                case 1 -> "sftp.progress.bytes";
                default -> "sftp.progress.status";
            });
        }

        @Override public Object getValueAt(int index, int column) {
            if (index >= rows.size()) {
                var download = previousDownloads.get(index - rows.size());
                return switch (column) {
                    case 0 -> download.name();
                    case 1 -> sizeText.apply(download.size()) + " / " + sizeText.apply(download.size());
                    default -> i18n.get(State.DONE.label);
                };
            }
            Row row = rows.get(index);
            return switch (column) {
                case 0 -> row.name;
                case 1 -> sizeText.apply(row.sent) + " / " + sizeText.apply(row.size);
                default -> i18n.get(row.state.label);
            };
        }
    }
}
