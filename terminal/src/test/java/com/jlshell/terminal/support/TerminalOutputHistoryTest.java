package com.jlshell.terminal.support;

import com.jediterm.terminal.model.CharBuffer;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.util.CharUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalOutputHistoryTest {
    private final TerminalTextBuffer buffer = new TerminalTextBuffer(80, 8, new StyleState(), 2500);
    private final TerminalOutputHistory history = new TerminalOutputHistory(buffer);

    @Test
    void snapshotsScrollbackAndPrimaryScreenOnly() {
        assertEquals("", history.snapshot());
        buffer.writeString(0, 1, new CharBuffer("first"));
        buffer.moveScreenLinesToHistory();
        buffer.writeString(0, 1, new CharBuffer("second"));
        assertEquals("first\nsecond", history.snapshot());
        assertSame(history.snapshot(), history.snapshot());
        buffer.useAlternateBuffer(true);
        buffer.writeString(0, 1, new CharBuffer("private editor"));
        assertEquals("first\nsecond", history.snapshot());
        buffer.useAlternateBuffer(false);
        buffer.writeString(0, 2, new CharBuffer("last"));
        assertEquals("first\nsecond\nlast", history.snapshot());
    }

    @Test
    void rejoinsSoftWrapsBeforeFiltering() {
        buffer.writeString(0, 1, new CharBuffer("pass"));
        buffer.setLineWrapped(0, true);
        buffer.writeString(0, 2, new CharBuffer("word=test"));
        buffer.writeString(0, 3, new CharBuffer("output"));
        assertEquals("•••\noutput", history.snapshot());
    }

    @Test
    void stripsControlsAndMasksCommonSecretsAndPrivateKeys() {
        assertEquals("中abc", TerminalOutputHistory.scrub("中" + CharUtils.DWC + "a\u001bb\u202ec"));
        String result = TerminalOutputHistory.scrub("""
                visible
                export AWS_SECRET_ACCESS_KEY=hidden
                {"token":"hidden"}
                mysql://user:hidden@db
                -----BEGIN OPENSSH PRIVATE KEY-----
                hidden
                -----END OPENSSH PRIVATE KEY-----
                done""");
        assertTrue(result.startsWith("visible\n"));
        assertTrue(result.endsWith("\ndone"));
        assertFalse(result.contains("hidden"));
        assertFalse(result.contains("PRIVATE KEY"));
        assertFalse(TerminalOutputHistory.scrub("hidden\n-----END PRIVATE KEY-----").contains("hidden"));
    }

    @Test
    void keepsLatestOutputWithoutSplittingSurrogatePairs() {
        String tail = "x".repeat(65535);
        assertEquals(tail, TerminalOutputHistory.scrub("old😀" + tail));
    }
}
