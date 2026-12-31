package com.jlshell.ui.swing;

import com.jlshell.terminal.model.TerminalHistory;
import com.jlshell.terminal.support.TerminalHistoryDivider;
import com.jlshell.ui.service.I18nService;

import javax.swing.*;
import java.awt.*;
import java.util.HashMap;

/** Offline transcript and bounded workspace snapshots. Live tabs use native scrollback. */
public final class TerminalHistoryView {
    private TerminalHistoryView() {}

    /** A disconnected tab, including a tab recovered before any live connection exists. */
    public static JPanel panel(TerminalHistory history, String reason, I18nService i18n, Runnable reconnect,
                               boolean disableOnRetry) {
        var panel = new JPanel(new BorderLayout());
        var message = new JPanel(new BorderLayout(8, 0));
        message.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        var label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(reason);
        label.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.TERMINAL));
        message.add(label);
        if (reconnect != null) {
            var retry = new JButton(i18n.get("terminal.disconnected.reconnect"), new WorkbenchIcon(WorkbenchIcon.Kind.REFRESH));
            retry.setName("terminal.reconnect");
            retry.addActionListener(event -> {
                if (disableOnRetry) retry.setEnabled(false);
                SwingUtilities.invokeLater(reconnect);
            });
            message.add(retry, BorderLayout.EAST);
        }
        if (history.sessions().isEmpty()) {
            panel.setLayout(new GridBagLayout());
            panel.add(message);
        } else {
            panel.add(message, BorderLayout.NORTH);
            panel.add(transcript(history, i18n));
        }
        return panel;
    }

    private static JScrollPane transcript(TerminalHistory history, I18nService i18n) {
        var rows = new StringBuilder();
        var dividers = new HashMap<Integer, TerminalHistoryDivider>();
        int line = 0;
        for (var session : history.sessions()) {
            if (!rows.isEmpty()) rows.append('\n');
            rows.append(session.text()).append('\n');
            line += (int) session.text().chars().filter(ch -> ch == '\n').count() + 1;
            dividers.put(line++, new TerminalHistoryDivider(session));
        }
        var text = new JTextArea(rows.toString()) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                // Long command lines can scroll sideways. Anchor the rule to the visible area.
                var visible = getVisibleRect();
                int height = getRowHeight();
                int top = getInsets().top;
                int first = Math.max(0, (visible.y - top) / height);
                int last = Math.min(getLineCount() - 1, (visible.y + visible.height - top) / height);
                for (int row = first; row <= last; row++) {
                    var divider = dividers.get(row);
                    if (divider != null) {
                        divider.paint((Graphics2D) g, visible.x + 8, top + row * height, visible.width - 16,
                                height, getForeground(), getFont().getSize2D(), i18n::get);
                    }
                }
            }
        };
        text.setName("terminal.history.text");
        text.setEditable(false);
        text.setMargin(new Insets(8, 8, 8, 8));
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, UIManager.getFont("Label.font").getSize()));
        var scroll = new JScrollPane(text);
        // The centered rules have to be redrawn when the text scrolls horizontally.
        scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setPreferredSize(new Dimension(0, 0));
        text.setCaretPosition(text.getDocument().getLength());
        SwingUtilities.invokeLater(() -> {
            var bar = scroll.getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
            scroll.getHorizontalScrollBar().setValue(0);
        });
        return scroll;
    }
}
