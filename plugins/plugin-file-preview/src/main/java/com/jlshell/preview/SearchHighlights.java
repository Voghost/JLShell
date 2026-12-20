package com.jlshell.preview;

import java.awt.*;
import java.util.Arrays;
import javax.swing.text.*;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

/** Literal matches, one Swing highlight per editor even when a page has thousands of hits. */
final class SearchHighlights extends DefaultHighlighter.DefaultHighlightPainter {
    private static final String KEY = SearchHighlights.class.getName();
    private final int length;
    private int[] hits = new int[32];
    private int count;
    private Object tag;

    private SearchHighlights(String text, String query) {
        super(null);
        length = query.length();
        new LiteralSearch(query).forEachMatch(text, at -> {
            if (count == hits.length) hits = Arrays.copyOf(hits, count * 2);
            hits[count++] = at;
        });
    }

    static int mark(RSyntaxTextArea editor, String query) {
        var old = (SearchHighlights) editor.getClientProperty(KEY);
        if (old != null) {
            editor.getHighlighter().removeHighlight(old.tag);
            editor.putClientProperty(KEY, null);
        }
        int size = editor.getDocument().getLength();
        if (query.isEmpty() || query.length() > size) return 0;
        try {
            var marks = new SearchHighlights(editor.getText(0, size), query);
            if (marks.count == 0) return 0;
            marks.tag = editor.getHighlighter().addHighlight(0, size, marks);
            editor.putClientProperty(KEY, marks);
            return marks.count;
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    private int atOrAfter(int offset) {
        int index = Arrays.binarySearch(hits, 0, count, offset);
        return index >= 0 ? index : -index - 1;
    }

    /** Stay in the visible document when possible. At either edge let the reader search other pages. */
    static boolean selectOnPage(RSyntaxTextArea editor, boolean forward) {
        return select(editor, forward, false) > 0;
    }

    /** Select the next/previous match with wrap-around, returning its one-based index. */
    static int select(RSyntaxTextArea editor, boolean forward) {
        return select(editor, forward, true);
    }

    private static int select(RSyntaxTextArea editor, boolean forward, boolean wrap) {
        var marks = (SearchHighlights) editor.getClientProperty(KEY);
        if (marks == null) return 0;
        int index = forward ? marks.atOrAfter(editor.getSelectionEnd())
                : marks.atOrAfter(editor.getSelectionStart()) - 1;
        if (!wrap && (index < 0 || index >= marks.count)) return 0;
        index = Math.floorMod(index, marks.count);
        int start = marks.hits[index];
        if (editor.isCodeFoldingEnabled()) {
            editor.getFoldManager().ensureOffsetNotInClosedFold(start);
            editor.getFoldManager().ensureOffsetNotInClosedFold(start + marks.length - 1);
        }
        editor.select(start, start + marks.length);
        editor.getCaret().setSelectionVisible(true);
        return index + 1;
    }

    @Override public Shape paintLayer(Graphics g, int p0, int p1, Shape bounds, JTextComponent component, View view) {
        var editor = (RSyntaxTextArea) component;
        // RSyntaxTextArea paints one visual line at a time. Bound work on unwrapped megabyte lines too.
        Rectangle clip = g.getClipBounds();
        if (p1 - p0 > 2048 && clip != null && !editor.getLineWrap()) {
            try {
                var row = editor.modelToView2D(p0);
                if (row != null) {
                    int y = (int) row.getCenterY();
                    p0 = Math.max(p0, editor.viewToModel2D(new Point(clip.x, y)) - 1);
                    p1 = Math.min(p1, editor.viewToModel2D(new Point(clip.x + clip.width, y)) + 1);
                }
            } catch (BadLocationException ignored) { return null; }
        }
        g.setColor(editor.getMarkAllHighlightColor());
        Rectangle painted = null;
        for (int i = atOrAfter(p0 - length + 1); i < count && hits[i] < p1; i++) {
            int from = Math.max(p0, hits[i]);
            int to = Math.min(p1, hits[i] + length);
            if (from >= to || (editor.getCaret().isSelectionVisible()
                    && from >= editor.getSelectionStart() && to <= editor.getSelectionEnd())) continue;
            try {
                var rect = view.modelToView(from, Position.Bias.Forward, to, Position.Bias.Backward, bounds).getBounds();
                g.fillRect(rect.x, rect.y, Math.max(1, rect.width), rect.height);
                if (painted == null) painted = rect;
                else painted.add(rect);
            } catch (BadLocationException ignored) { break; }
        }
        return painted;
    }
}
