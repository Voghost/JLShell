package com.jlshell.ui.swing;

import com.jlshell.terminal.service.TerminalViewHandle;

import javax.swing.*;
import java.awt.*;
import java.util.Objects;

/** Offline transcript and bounded workspace snapshots. Live tabs use native scrollback. */
public final class TerminalHistoryView {
    private static final int MAX_CHARS = 64 * 1024;

    private TerminalHistoryView() {}

    public static String snapshot(TerminalViewHandle handle) {
        return handle == null ? "" : Objects.requireNonNullElse(handle.historySnapshot(), "");
    }

    public static String combine(String previous, String current) {
        if (previous == null || previous.isBlank()) return tail(current);
        if (current == null || current.isBlank()) return tail(previous);
        if (current.length() >= MAX_CHARS) return tail(current);
        return tail(tail(previous) + "\n" + TerminalViewHandle.HISTORY_SEPARATOR + "\n" + current);
    }

    private static String tail(String text) {
        if (text == null) return "";
        if (text.length() <= MAX_CHARS) return text;
        int start = text.length() - MAX_CHARS;
        if (Character.isLowSurrogate(text.charAt(start))) start++;
        return text.substring(start);
    }

    /** A disconnected tab, including a tab recovered before any live connection exists. */
    public static JPanel panel(String history, String reason, String reconnectLabel, Runnable reconnect) {
        return panel(history, reason, reconnectLabel, reconnect, true);
    }

    public static JPanel panel(String history, String reason, String reconnectLabel, Runnable reconnect,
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
            var retry = new JButton(reconnectLabel, new WorkbenchIcon(WorkbenchIcon.Kind.REFRESH));
            retry.setName("terminal.reconnect");
            retry.addActionListener(event -> {
                if (disableOnRetry) retry.setEnabled(false);
                SwingUtilities.invokeLater(reconnect);
            });
            message.add(retry, BorderLayout.EAST);
        }
        if (history == null || history.isBlank()) {
            panel.setLayout(new GridBagLayout());
            panel.add(message);
        } else {
            panel.add(message, BorderLayout.NORTH);
            panel.add(transcript(history));
        }
        return panel;
    }

    private static JScrollPane transcript(String history) {
        var text = new JTextArea(tail(history));
        text.setName("terminal.history.text");
        text.setEditable(false);
        text.setMargin(new Insets(8, 8, 8, 8));
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, UIManager.getFont("Label.font").getSize()));
        var scroll = new JScrollPane(text);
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
