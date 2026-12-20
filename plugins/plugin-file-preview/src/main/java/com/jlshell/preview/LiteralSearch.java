package com.jlshell.preview;

import java.util.function.IntConsumer;

/** Case-insensitive KMP, shared by visible-page highlights and interruptible file scans. */
final class LiteralSearch {
    private final char[] pattern;
    private final int[] fallback;

    LiteralSearch(String query) {
        if (query.isEmpty()) throw new IllegalArgumentException("Empty search text");
        pattern = query.toCharArray();
        fallback = new int[pattern.length];
        for (int i = 0; i < pattern.length; i++) pattern[i] = fold(pattern[i]);
        for (int i = 1; i < pattern.length; i++) fallback[i] = advance(fallback[i - 1], pattern[i]);
    }

    int length() { return pattern.length; }

    private static char fold(char c) { return Character.toLowerCase(Character.toUpperCase(c)); }

    private int advance(int matched, char c) {
        while (matched > 0 && c != pattern[matched]) matched = fallback[matched - 1];
        return c == pattern[matched] ? matched + 1 : matched;
    }

    /** A single alert or code fragment contributes one non-overlapping highlight. */
    void forEachMatch(String text, IntConsumer accept) {
        for (int i = 0, matched = 0; i < text.length(); i++) {
            matched = advance(matched, fold(text.charAt(i)));
            if (matched == length()) {
                accept.accept(i + 1 - matched);
                matched = 0;
            }
        }
    }

    /** Scan a block for the first/last hit starting before max, including a possible overlapping last hit. */
    int find(String text, int max, boolean forward) throws InterruptedException {
        int result = -1, matched = 0;
        for (int i = 0; i < text.length(); i++) {
            if ((i & 0x3fff) == 0 && Thread.currentThread().isInterrupted()) throw new InterruptedException();
            matched = advance(matched, fold(text.charAt(i)));
            if (matched == length()) {
                int at = i + 1 - matched;
                if (at >= max) break;
                if (forward) return at;
                result = at;
                matched = fallback[matched - 1];
            }
        }
        return result;
    }
}
