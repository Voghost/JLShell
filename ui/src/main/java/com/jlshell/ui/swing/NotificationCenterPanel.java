package com.jlshell.ui.swing;

import com.jlshell.core.support.RecentApplicationLogs;
import com.jlshell.core.support.RecentApplicationLogs.Category;
import com.jlshell.core.support.RecentApplicationLogs.Entry;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** EDT only. Keep the user's category and selection when background work publishes a result. */
final class NotificationCenterPanel extends JPanel {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private final Function<String,String> text;
    private final RecentApplicationLogs logs;
    private final JList<Entry> list = new JList<>();
    private final CardLayout cards = new CardLayout();
    private final JPanel content = panel(cards);
    private final JButton read, clear;
    private final JLabel title = new JLabel();
    private Category category;
    private Entry[] displayed;
    private int hoverIndex = -1;

    NotificationCenterPanel(Function<String,String> text, RecentApplicationLogs logs, boolean desktop,
                            Consumer<Boolean> toggle, Runnable close, Consumer<Entry> open) {
        super(new BorderLayout(0, 10));
        this.text = text;
        this.logs = logs;
        setName("notifications");
        setOpaque(false);
        title.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.BELL));
        title.setIconTextGap(8);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 2));
        JPanel top = panel(new BorderLayout(8, 12));
        top.add(title);
        JPanel tools = panel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
        read = action("notifications.read", logs::markAllRead);
        clear = action("notifications.clear", () -> logs.clear(category));
        tools.add(read);
        tools.add(clear);
        JButton dismiss = action("tab.close", close);
        dismiss.setText(null);
        dismiss.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.CLOSE));
        tools.add(dismiss);
        top.add(tools, BorderLayout.EAST);

        JPanel filters = panel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        ButtonGroup group = new ButtonGroup();
        addFilter(filters, group, null);
        for (Category value : Category.values()) addFilter(filters, group, value);
        top.add(filters, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        list.setName("status.activities");
        list.setOpaque(false);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new Row());
        installNavigation(open);
        list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_C, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "copy");
        list.getActionMap().put("copy", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                Entry item = list.getSelectedValue();
                if (item != null) Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(message(item, text)), null);
            }
        });
        JScrollPane scroll = new JScrollPane(list);
        scroll.setOpaque(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getViewport().setOpaque(false);
        scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        // Invalidate variable row heights when the available width changes.
        scroll.getViewport().addChangeListener(e -> {
            int width = scroll.getViewport().getExtentSize().width;
            if (width > 0 && width != list.getFixedCellWidth()) list.setFixedCellWidth(width);
        });
        content.add(scroll, "entries");
        JLabel empty = new JLabel(text.apply("statusbar.noLogs"), SwingConstants.CENTER);
        empty.setForeground(SwingTheme.color("secondary"));
        content.add(empty, "empty");
        content.setPreferredSize(new Dimension(440, 260));
        add(content);
        var nativeToggle = new JCheckBox(text.apply("notifications.desktop"), desktop);
        nativeToggle.setName("notifications.desktop");
        nativeToggle.setOpaque(false);
        nativeToggle.setToolTipText(text.apply("notifications.privacy"));
        nativeToggle.addActionListener(e -> toggle.accept(nativeToggle.isSelected()));
        JPanel bottom = panel(new BorderLayout());
        bottom.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, SwingTheme.color("border")),
                BorderFactory.createEmptyBorder(8, 0, 0, 0)));
        bottom.add(nativeToggle, BorderLayout.WEST);
        JLabel hint = new JLabel(text.apply("notifications.privacy"));
        hint.setForeground(SwingTheme.color("secondary"));
        bottom.add(hint, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);
        update(logs.snapshot());
    }

    void focusEntries() {
        SwingUtilities.invokeLater(() -> {
            if (list.isShowing()) list.requestFocusInWindow();
        });
    }

    private void installNavigation(Consumer<Entry> open) {
        list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openNotification");
        list.getActionMap().put("openNotification", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                Entry item = list.getSelectedValue();
                if (item != null) open.accept(item);
            }
        });
        var mouse = new MouseAdapter() {
            private Entry pressed;

            @Override public void mouseMoved(MouseEvent event) { hover(cardAt(event.getPoint())); }
            @Override public void mouseExited(MouseEvent event) { hover(-1); }

            @Override public void mousePressed(MouseEvent event) {
                int index = cardAt(event.getPoint());
                pressed = index < 0 ? null : list.getModel().getElementAt(index);
                // BasicListUI selects the nearest row even if the pointer is below the last card.
                if (index < 0) list.clearSelection();
            }

            @Override public void mouseClicked(MouseEvent event) {
                if (!SwingUtilities.isLeftMouseButton(event) || event.getClickCount() != 1
                        || event.isPopupTrigger() || event.isControlDown() || event.isMetaDown()
                        || event.isShiftDown() || event.isAltDown()) return;
                int index = cardAt(event.getPoint());
                if (index < 0) {
                    list.clearSelection();
                    return;
                }
                Entry item = list.getModel().getElementAt(index);
                // An arriving notification can move a row between press and release.
                if (pressed != null && pressed.id() == item.id()) open.accept(item);
            }
        };
        list.addMouseListener(mouse);
        list.addMouseMotionListener(mouse);
    }

    private static Shape card(int width, int height) {
        return new RoundRectangle2D.Float(0, 1, width - 4, height - 4, 14, 14);
    }

    private int cardAt(Point point) {
        int index = list.locationToIndex(point);
        if (index < 0) return -1;
        Rectangle bounds = list.getCellBounds(index, index);
        return bounds != null && card(bounds.width, bounds.height).contains(point.x - bounds.x, point.y - bounds.y)
                ? index : -1;
    }

    private void hover(int index) {
        if (hoverIndex == index) return;
        int previous = hoverIndex;
        hoverIndex = index;
        list.setCursor(index < 0 ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (previous >= 0) list.repaint(list.getCellBounds(previous, previous));
        if (index >= 0) list.repaint(list.getCellBounds(index, index));
    }

    static String message(Entry entry, Function<String,String> text) {
        if (entry.approvalPending()) return text.apply("notifications.ai.approval");
        return entry.category() == Category.AI
                ? text.apply(entry.problem() ? "notifications.ai.failed" : "notifications.ai.done") : entry.message();
    }

    private static JPanel panel(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setOpaque(false);
        return p;
    }

    private JButton action(String key, Runnable action) {
        JButton button = new JButton(text.apply(key));
        button.setName(key);
        button.getAccessibleContext().setAccessibleName(button.getText());
        button.setToolTipText(button.getText());
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(4, 7, 4, 7));
        button.addActionListener(event -> action.run());
        return button;
    }

    private static String key(Category category) {
        return "notifications." + (category == null ? "ALL" : category.name());
    }

    private void addFilter(JPanel filters, ButtonGroup group, Category value) {
        JToggleButton button = new JToggleButton(text.apply(key(value)), value == null);
        button.setName(key(value));
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.putClientProperty("FlatLaf.style", "toolbar.spacingInsets: 0,0,0,0; toolbar.hoverBackground: $JLShell.headerHover;"
                + "toolbar.selectedBackground: fade($Component.focusColor,20%)");
        button.setMargin(new Insets(5, 10, 5, 10));
        button.addActionListener(e -> {
            category = value;
            list.clearSelection();
            update(logs.snapshot());
            if (list.getModel().getSize() > 0) list.ensureIndexIsVisible(0);
            focusEntries();
        });
        group.add(button);
        filters.add(button);
    }

    void update(List<Entry> entries) {
        long unread = entries.stream().filter(Entry::unread).count();
        title.setText(text.apply("statusbar.recentLogs") + (unread > 0 ? "  ·  " + unread : ""));
        read.setEnabled(unread > 0);
        Entry[] filtered = entries.stream().filter(e -> category == null || e.category() == category).toArray(Entry[]::new);
        if (java.util.Arrays.equals(filtered, displayed)) return;
        displayed = filtered;
        Entry selected = list.getSelectedValue();
        int previous = list.getSelectedIndex();
        boolean visible = previous >= 0 && list.getFirstVisibleIndex() <= previous && list.getLastVisibleIndex() >= previous;
        hover(-1);
        list.setListData(filtered);
        if (selected != null) {
            for (int index = 0; index < filtered.length; index++) {
                if (filtered[index].id() != selected.id()) continue;
                list.setSelectedIndex(index);
                if (visible) list.ensureIndexIsVisible(index);
                break;
            }
        }
        clear.setEnabled(filtered.length > 0);
        cards.show(content, filtered.length == 0 ? "empty" : "entries");
    }

    private final class Row extends JPanel implements ListCellRenderer<Entry> {
        private final JLabel meta = new JLabel(), time = new JLabel();
        private final JTextArea body = new JTextArea();
        private boolean selected, hovered, unread;

        Row() {
            super(new BorderLayout(0, 4));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(10, 16, 10, 10));
            JPanel header = panel(new BorderLayout());
            meta.setFont(meta.getFont().deriveFont(Font.BOLD));
            time.setForeground(SwingTheme.color("secondary"));
            time.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 16));
            header.add(meta);
            header.add(time, BorderLayout.EAST);
            add(header, BorderLayout.NORTH);
            body.setOpaque(false);
            body.setEditable(false);
            body.setLineWrap(true);
            body.setWrapStyleWord(true);
            body.setFont(UIManager.getFont("Label.font"));
            body.setBorder(null);
            add(body);
        }

        @Override public Component getListCellRendererComponent(JList<? extends Entry> source, Entry entry, int index,
                                                                boolean isSelected, boolean focus) {
            selected = isSelected;
            hovered = index == hoverIndex;
            unread = entry.unread();
            boolean success = "SUCCESS".equals(entry.level());
            String label = text.apply(key(entry.category()));
            if (entry.approvalPending()) label += "  ·  " + text.apply("notifications.pending");
            else if ("ERROR".equals(entry.level())) label += "  ·  " + text.apply("notifications.failed");
            else if (entry.problem()) label += "  ·  " + text.apply("statusbar.needsAttention");
            else if (success) label += "  ·  " + text.apply("notifications.success");
            if (entry.occurrences() > 1) label += "  ×" + entry.occurrences();
            meta.setText(label);
            meta.setForeground(SwingTheme.color(entry.approvalPending() ? "notificationPending" : entry.problem() ? "notificationError" :
                    success ? "notificationSuccess" : "secondary"));
            time.setText(TIME.format(entry.time()));
            body.setText(message(entry, text));
            body.setSize(Math.max(160, source.getFixedCellWidth() - 28), Short.MAX_VALUE);
            getAccessibleContext().setAccessibleName(label + " " + body.getText());
            return this;
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(SwingTheme.color(selected ? "tabSelection" : hovered ? "headerPressed" : "headerHover"));
            g.fill(card(getWidth(), getHeight()));
            int x = getWidth() - 17, y = 10 + time.getHeight() / 2;
            g.setColor(SwingTheme.color("secondary"));
            g.setStroke(new BasicStroke(1.25f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawPolyline(new int[]{x, x + 3, x}, new int[]{y - 3, y, y + 3}, 3);
            if (unread) {
                g.setColor(UIManager.getColor("Component.focusColor"));
                g.fillOval(5, 8 + meta.getHeight() / 2, 6, 6);
            }
            g.dispose();
        }
    }
}
