package com.jlshell.terminal.support;

import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.CharBuffer;
import com.jediterm.terminal.model.LinesStorage;
import com.jediterm.terminal.model.TerminalLine;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.util.CharUtils;
import com.jlshell.terminal.model.TerminalHistory;

import java.util.ArrayList;

/**
 * A display-only prefix of the primary scrollback. All access is under the terminal buffer lock.
 * Never pass recovered text to the emulator, PTY, or the new session's output listeners.
 */
final class RestoredScrollback {
    // A single blank cell reserves a row. The rule and clock are decoration, not selectable shell text.
    private static final class DividerStyle extends TextStyle {
        final TerminalHistoryDivider divider;
        DividerStyle(TerminalHistory.Session session) {
            divider = new TerminalHistoryDivider(session);
        }
    }
    private final TerminalLine[] lines;
    private final boolean wideAmbiguous;
    private LinesStorage primary;
    private final TerminalLine boundary;

    RestoredScrollback(TerminalHistory history, boolean wideAmbiguous) {
        this.wideAmbiguous = wideAmbiguous;
        var restored = new ArrayList<TerminalLine>();
        for (var session : history.sessions()) {
            for (String row : TerminalOutputHistory.scrub(session.text()).split("\n")) {
                restored.add(new TerminalLine(new TerminalLine.TextEntry(TextStyle.EMPTY, new CharBuffer(cells(row)))));
            }
            restored.add(new TerminalLine(new TerminalLine.TextEntry(new DividerStyle(session), new CharBuffer(" "))));
        }
        boundary = restored.removeLast();
        lines = restored.toArray(TerminalLine[]::new);
    }

    // Like JediTerm, reserve a continuation cell for wide BMP characters. Supplementary
    // characters already occupy two UTF-16 positions. Keep both together when wrapping.
    private String cells(String text) {
        var result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            result.append(ch);
            if (!Character.isSurrogate(ch) && CharUtils.isDoubleWidthCharacter(ch, wideAmbiguous)) {
                result.append(CharUtils.DWC);
            }
        }
        return result.toString();
    }

    void prepend(TerminalTextBuffer buffer) {
        if (buffer.isUsingAlternateBuffer()) return;
        primary = buffer.getHistoryLinesStorage();
        int width = Math.max(2, buffer.getWidth());
        primary.addToTop(boundary);
        // Prepend newest first. The bounded ring drops excess old rows, never live output.
        var wraps = new ArrayList<TerminalLine>();
        for (int i = lines.length - 1; i >= 0; i--) {
            // Reuse unchanged rows during a window drag. Only split rows wider than the viewport.
            if (lines[i].length() <= width) {
                if (!addRow(lines[i])) return;
                continue;
            }
            String line = lines[i].getText();
            int start = 0;
            do {
                int end = Math.min(line.length(), start + width);
                if (end < line.length() && (line.charAt(end) == CharUtils.DWC || Character.isLowSurrogate(line.charAt(end)))) {
                    end--;
                }
                var row = new TerminalLine(new TerminalLine.TextEntry(TextStyle.EMPTY, new CharBuffer(line.substring(start, end))));
                row.setWrapped(end < line.length());
                wraps.add(row);
                start = end;
            } while (start < line.length());
            while (!wraps.isEmpty()) {
                if (!addRow(wraps.removeLast())) return;
            }
        }
    }

    private boolean addRow(TerminalLine row) {
        int size = primary.getSize();
        primary.addToTop(row);
        return primary.getSize() > size;
    }

    // A remote process can print the same glyphs, but cannot create our boundary object.
    int liveCount(LinesStorage storage) {
        return storage.getSize() - (storage == primary ? storage.indexOf(boundary) + 1 : 0);
    }

    static boolean isBoundary(TerminalLine line) {
        return divider(line) != null;
    }

    static TerminalHistoryDivider divider(TerminalLine line) {
        return line.getStyleAt(0) instanceof DividerStyle style ? style.divider : null;
    }

    /** Width reflow can pull history into empty screen rows. Isolate this prefix first. */
    boolean detach() {
        if (primary == null) return true; // restored while an alternate screen was active
        int last = primary.indexOf(boundary);
        for (int i = 0; i <= last; i++) primary.removeFromTop();
        primary = null;
        return last >= 0; // respect a cleared or fully evicted history
    }
}
