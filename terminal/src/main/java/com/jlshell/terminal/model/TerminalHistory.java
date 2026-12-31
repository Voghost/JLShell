package com.jlshell.terminal.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Display-only workspace history. A session's times never come from terminal output. */
public record TerminalHistory(List<Session> sessions) {
    public static final TerminalHistory EMPTY = new TerminalHistory(List.of());
    private static final String OLD_SEPARATOR = "────────────────────────";
    private static final int MAX_CHARS = 64 * 1024;
    private static final int SEPARATOR_COST = OLD_SEPARATOR.length() + 2;

    /** Times are epoch milliseconds. Zero means open or unknown (legacy or interrupted shutdown). */
    public record Session(String text, long disconnectedAt, long resumedAt) {}

    public TerminalHistory {
        sessions = List.copyOf(sessions);
    }

    /** Split only the old workspace format. A similar line in new shell output is ordinary text. */
    public static TerminalHistory legacy(String text) {
        if (text == null || text.isBlank()) return EMPTY;
        var parts = new ArrayList<Session>();
        for (String part : text.split("\n" + OLD_SEPARATOR + "\n")) {
            if (!part.isBlank()) parts.add(new Session(part, 0, 0));
        }
        return new TerminalHistory(parts);
    }

    public TerminalHistory append(String current) {
        if (current == null || current.isBlank()) return this;
        int remaining = MAX_CHARS - current.length();
        var kept = new ArrayDeque<Session>();
        kept.add(new Session(tail(current, MAX_CHARS), 0, 0));
        for (int i = sessions.size() - 1; i >= 0 && remaining > SEPARATOR_COST; i--) {
            Session part = sessions.get(i);
            remaining -= SEPARATOR_COST;
            if (part.text().length() > remaining) {
                String text = tail(part.text(), remaining);
                if (!text.isEmpty()) kept.addFirst(new Session(text, part.disconnectedAt(), part.resumedAt()));
                break;
            }
            kept.addFirst(part);
            remaining -= part.text().length();
        }
        return new TerminalHistory(List.copyOf(kept));
    }

    private static String tail(String text, int limit) {
        if (text.length() <= limit) return text;
        int start = text.length() - limit;
        if (Character.isLowSurrogate(text.charAt(start))) start++;
        return text.substring(start);
    }

    public TerminalHistory disconnected(long at) {
        if (sessions.isEmpty() || at <= 0) return this;
        Session last = sessions.getLast();
        if (last.disconnectedAt() != 0 || last.resumedAt() != 0) return this;
        return replaceLast(new Session(last.text(), at, 0));
    }

    public TerminalHistory resumed(long at) {
        if (sessions.isEmpty() || at <= 0) return this;
        Session last = sessions.getLast();
        if (last.resumedAt() != 0) return this;
        return replaceLast(new Session(last.text(), last.disconnectedAt(), at));
    }

    private TerminalHistory replaceLast(Session last) {
        var result = new ArrayList<>(sessions);
        result.set(result.size() - 1, last);
        return new TerminalHistory(result);
    }
}
