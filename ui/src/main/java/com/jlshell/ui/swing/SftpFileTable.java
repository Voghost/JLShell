package com.jlshell.ui.swing;

import com.jlshell.sftp.model.RemoteFileType;

import javax.swing.*;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** Both file panes share column metrics, sort indicators and full-row feedback. */
final class SftpFileTable extends JTable {
    private int hover = -1;
    private int lastWidth = -1;
    private Font lastFont;
    private int fullDateWidth;
    private Font metadata;

    SftpFileTable(TableModel model) {
        super(model);
        setFont(UIManager.getFont("defaultFont").deriveFont(Font.PLAIN));
        setAutoResizeMode(AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        setAutoCreateRowSorter(true);
        getTableHeader().setDefaultRenderer(new Heading());
        updateMetrics();
        addPropertyChangeListener("font", event -> updateMetrics());
        var rollover = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent event) { hover(rowAtPoint(event.getPoint())); }
            @Override public void mouseExited(MouseEvent event) { hover(-1); }
        };
        addMouseMotionListener(rollover);
        addMouseListener(rollover);
        model.addTableModelListener(event -> hover(-1));
    }

    static JScrollPane scroll(JTable table) {
        table.setOpaque(false);
        table.setFillsViewportHeight(true);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        var header = table.getTableHeader();
        header.setOpaque(false);
        header.setReorderingAllowed(false);
        header.putClientProperty("FlatLaf.style", "separatorColor: #00000000; bottomSeparatorColor: #00000000; height: 24");
        var scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        // Install before addNotify so the column header stays translucent across dock moves.
        scroll.setColumnHeaderView(header);
        for (var viewport : java.util.List.of(scroll.getViewport(), scroll.getColumnHeader())) {
            viewport.setOpaque(false);
            viewport.setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        }
        return scroll;
    }

    static class DetailsRenderer extends DefaultTableCellRenderer {
        DetailsRenderer() { putClientProperty("html.disable", true); }

        @Override public Component getTableCellRendererComponent(JTable table, Object value,
                boolean selected, boolean focused, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, false, row, column);
            setOpaque(selected);
            setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
            setIcon(column == 0 ? SftpFileIcon.of(getText(), RemoteFileType.FILE) : null);
            setIconTextGap(7);
            setToolTipText(getText());
            return this;
        }
    }

    // Keep the file type visible even when the full name only fits in the tooltip.
    void fitName(JLabel label, String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || name.length() - dot > 10) return;
        var metrics = getFontMetrics(getFont());
        var padding = label.getInsets();
        int space = getColumnModel().getColumn(0).getWidth() - padding.left - padding.right
                - label.getIcon().getIconWidth() - label.getIconTextGap();
        if (metrics.stringWidth(name) <= space) return;
        String extension = name.substring(dot);
        int remaining = space - metrics.stringWidth(extension);
        if (remaining > metrics.stringWidth("...")) {
            label.setText(BasicGraphicsUtils.getClippedString(label, metrics, name.substring(0, dot), remaining) + extension);
        }
    }

    private void updateMetrics() {
        var font = getFont();
        metadata = font.deriveFont(Math.max(11f, font.getSize2D() - 1));
        setRowHeight(Math.max(28, getFontMetrics(font).getHeight() + 9));
        getTableHeader().setFont(metadata);
        revalidate();
    }

    private void hover(int row) {
        if (hover == row) return;
        if (hover >= 0) repaint(0, hover * getRowHeight(), getWidth(), getRowHeight());
        hover = row;
        if (hover >= 0) repaint(0, hover * getRowHeight(), getWidth(), getRowHeight());
    }

    @Override protected void paintComponent(Graphics graphics) {
        var g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        var visible = getVisibleRect();
        var clip = g.getClipBounds();
        if (clip == null) clip = visible;
        int height = getRowHeight();
        int last = Math.min((clip.y + clip.height) / height, getRowCount() - 1);
        int drop = getDropLocation() == null ? -1 : getDropLocation().getRow();
        for (int row = Math.max(0, clip.y / height); row <= last; row++) {
            boolean selected = row == drop || isRowSelected(row);
            if (!selected && row != hover) continue;
            g.setColor(SwingTheme.color(selected ? "tabSelection" : "headerHover"));
            g.fillRoundRect(visible.x + 4, row * height + 1, visible.width - 8, height - 2, 10, 10);
        }
        g.dispose();
        super.paintComponent(graphics);
    }

    /** Only scroll below the minimum readable width. Never hide the permissions column. */
    @Override public boolean getScrollableTracksViewportWidth() {
        return getParent() instanceof JViewport viewport && minimumWidth() <= viewport.getWidth();
    }

    @Override public Dimension getPreferredSize() {
        var size = super.getPreferredSize();
        if (metadata != null) size.width = minimumWidth();
        return size;
    }

    private int minimumWidth() {
        int width = 116;
        for (int col = 1; col < getColumnCount(); col++) width += widthFor(col);
        return width;
    }

    private int widthFor(int column) {
        var metrics = getFontMetrics(metadata);
        String sample = switch (column) {
            case 1 -> "1023.9 MB";
            case 2 -> "00-00 00:00";
            case 3 -> "rwxrwxrwx";
            default -> throw new IllegalArgumentException();
        };
        // Keep room for the header sort icon, also with longer translated labels.
        return Math.max(metrics.stringWidth(sample), metrics.stringWidth(getColumnName(column)) + 14) + 16;
    }

    @Override public void doLayout() {
        // Preserve manual column adjustments until the pane or font changes.
        if (getTableHeader().getResizingColumn() == null && (lastWidth != getWidth() || !getFont().equals(lastFont))) {
            lastWidth = getWidth();
            lastFont = getFont();
            int minimum = minimumWidth();
            int available = Math.max(minimum, lastWidth);
            fullDateWidth = getFontMetrics(metadata).stringWidth("2000-00-00 00:00") + 16;
            boolean full = available - minimum >= fullDateWidth - widthFor(2) + 32;
            for (int i = 1; i < getColumnCount(); i++) {
                var column = getColumnModel().getColumn(i);
                int width = (i == 2 && full) ? fullDateWidth : widthFor(i);
                column.setMinWidth(widthFor(i));
                column.setPreferredWidth(width);
                available -= width;
            }
            var name = getColumnModel().getColumn(0);
            name.setMinWidth(96);
            name.setPreferredWidth(available);
        }
        super.doLayout();
    }

    boolean fullDate() { return getColumnModel().getColumn(2).getWidth() >= fullDateWidth; }

    void styleCell(JLabel cell, int column, boolean heading, boolean selected) {
        cell.setOpaque(false);
        cell.setFont(heading || column != 0 ? metadata : getFont());
        cell.setForeground(!heading && (column == 0 || selected) ? getForeground() : SwingTheme.color("secondary"));
        cell.setHorizontalAlignment(column == 1 ? SwingConstants.RIGHT : SwingConstants.LEFT);
        cell.setBorder(BorderFactory.createEmptyBorder(0, column == 0 ? 12 : 6, 0, 8));
        cell.setIconTextGap(7);
    }

    private final class Heading extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                                  boolean focused, int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            styleCell(this, column, true, false);
            setHorizontalTextPosition(SwingConstants.LEFT);
            setIconTextGap(3);
            var keys = table.getRowSorter().getSortKeys();
            if (!keys.isEmpty() && keys.getFirst().getColumn() == column) {
                setForeground(SwingTheme.color("formLink"));
                setIcon(UIManager.getIcon(keys.getFirst().getSortOrder() == SortOrder.ASCENDING
                        ? "Table.ascendingSortIcon" : "Table.descendingSortIcon"));
            } else setIcon(null);
            return this;
        }
    }
}
