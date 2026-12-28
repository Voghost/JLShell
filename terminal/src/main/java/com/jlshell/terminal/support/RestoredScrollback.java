package com.jlshell.terminal.support;

import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.CharBuffer;
import com.jediterm.terminal.model.LinesStorage;
import com.jediterm.terminal.model.TerminalLine;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.util.CharUtils;

import java.util.ArrayList;
import java.util.EnumSet;

import static com.jlshell.terminal.service.TerminalViewHandle.HISTORY_SEPARATOR;

/**
 * A display-only prefix of the primary scrollback. All access is under the terminal buffer lock.
 * Never pass recovered text to the emulator, PTY, or the new session's output listeners.
 */
final class RestoredScrollback {
    private static final TextStyle DIVIDER = new TextStyle(null, null, EnumSet.of(TextStyle.Option.DIM));
    private final TerminalLine[] lines;
    private final boolean wideAmbiguous;
    private LinesStorage primary;
    private TerminalLine boundary;

    RestoredScrollback(String text, boolean wideAmbiguous) {
        this.wideAmbiguous = wideAmbiguous;
        String[] rows = TerminalOutputHistory.scrub(text).split("\n");
        lines = new TerminalLine[rows.length];
        for (int i = 0; i < rows.length; i++) {
            TextStyle style = rows[i].equals(HISTORY_SEPARATOR) ? DIVIDER : TextStyle.EMPTY;
            lines[i] = new TerminalLine(new TerminalLine.TextEntry(style, new CharBuffer(cells(rows[i]))));
        }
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
        int count = Math.min(HISTORY_SEPARATOR.length(), width / (wideAmbiguous ? 2 : 1));
        boundary = new TerminalLine(new TerminalLine.TextEntry(DIVIDER, new CharBuffer(cells(HISTORY_SEPARATOR.substring(0, count)))));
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
        return line.getStyleAt(0) == DIVIDER;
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
