package com.jlshell.terminal.support;

import com.jediterm.terminal.model.LinesStorage;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.util.CharUtils;

import java.util.ArrayDeque;
import java.util.regex.Pattern;

/** Snapshots only text already rendered to the primary screen. Never observes input or the PTY stream. */
final class TerminalOutputHistory {
    private static final int MAX_ROWS = 2_000;
    private static final int MAX_CHARS = 64 * 1024;
    private static final Pattern CONTROLS = Pattern.compile(
            "[\\x00-\\x08\\x0b-\\x1f\\x7f-\\x9f\\u202a-\\u202e\\u2066-\\u2069" + CharUtils.DWC + "]");
    // Best effort only. Even filtered terminal output belongs in protected storage.
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)(?:password|passwd|pwd|passphrase|secret(?:[_-]?key)?|token|api[_-]?key|access[_-]?key|authorization|密码|口令)"
            + "[\"']?\\h*[:=：]|(?:--(?:password|token|api-key)|sshpass\\h+-p|\\bbearer)\\h+"
            + "|://[^\\s/@:]{1,128}:[^\\s/@]{1,512}@|\\b(?:gh[pousr]_|github_pat_|sk-)[\\w-]{16,}");
    private static final Pattern KEY_BOUNDARY = Pattern.compile("-----(BEGIN|END) [A-Z0-9 ]{0,40}PRIVATE KEY-----");

    private final TerminalTextBuffer buffer;
    // JediTerm switches to different line stores for full-screen applications. Never export
    // those screens (e.g. an open password editor). Keep the underlying shell's scrollback.
    private LinesStorage screen;
    private LinesStorage scrollback;
    private volatile boolean dirty = true;
    private String cached = "";

    TerminalOutputHistory(TerminalTextBuffer buffer) {
        this.buffer = buffer;
        buffer.lock();
        try {
            rememberPrimary();
            buffer.addModelListener(() -> dirty = true);
        } finally {
            buffer.unlock();
        }
    }

    private void rememberPrimary() {
        if (!buffer.isUsingAlternateBuffer()) {
            screen = buffer.getScreenLinesStorage();
            scrollback = buffer.getHistoryLinesStorage();
        }
    }

    /** Called on the EDT. Reuse the last completed snapshot if an output burst holds the lock. */
    String snapshot() {
        if (!dirty || !buffer.tryLock()) return cached;
        var pieces = new ArrayDeque<String>();
        int length = 0;
        try {
            dirty = false;
            rememberPrimary();
            if (screen == null) return cached;
            int first = Math.max(-scrollback.getSize(), screen.getSize() - MAX_ROWS);
            for (int row = screen.getSize() - 1; row >= first && length < MAX_CHARS; row--) {
                var line = row < 0 ? scrollback.get(scrollback.getSize() + row) : screen.get(row);
                // The workspace already owns the preceding sessions. Never append them twice.
                if (row < 0 && RestoredScrollback.isBoundary(line)) break;
                String text = line.getText();
                if (pieces.isEmpty() && text.isBlank()) continue;
                if (!pieces.isEmpty() && !line.isWrapped()) text += "\n";
                pieces.addFirst(text);
                length += text.length();
            }
        } finally {
            buffer.unlock();
        }
        // Join soft-wrapped rows before checking for secrets split at a window edge.
        var text = new StringBuilder(length);
        pieces.forEach(text::append);
        cached = scrub(text.toString());
        return cached;
    }

    static String scrub(String text) {
        String cleaned = CONTROLS.matcher(text).replaceAll("");
        var out = new StringBuilder(cleaned.length());
        boolean inKey = false;
        for (String line : cleaned.split("\n")) {
            var boundary = KEY_BOUNDARY.matcher(line);
            if (boundary.find()) {
                // A clipped scrollback can start inside a key block.
                if (!inKey && "END".equals(boundary.group(1))) out.setLength(0);
                inKey = "BEGIN".equals(boundary.group(1));
                if (inKey && boundary.find()) inKey = !"END".equals(boundary.group(1));
                line = "•••";
            } else if (inKey) {
                continue;
            } else if (SENSITIVE.matcher(line).find()) {
                line = "•••";
            }
            if (!out.isEmpty()) out.append('\n');
            out.append(line);
        }
        int start = Math.max(0, out.length() - MAX_CHARS);
        if (start > 0 && Character.isLowSurrogate(out.charAt(start))) start++;
        return out.substring(start);
    }
}
