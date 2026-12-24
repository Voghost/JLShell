package com.jlshell.terminal.support;

import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.BuiltInColorSchemeLoader;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerminalSchemeClassificationTest {
    @Test void defaultSchemesAreClassifiedAndRestorableFromThePicker() {
        var registry = new ColorSchemeRegistry(new BuiltInColorSchemeLoader(), null);
        assertTrue(TerminalColorScheme.light().isLight());
        assertFalse(TerminalColorScheme.dark().isLight());
        assertTrue(registry.findByName(TerminalColorScheme.light().name()).orElseThrow().isLight());
        // Late loading the stored palette must not change any of the startup fallback colors.
        assertEquals(TerminalColorScheme.dark(), registry.findByName("JLShell Bright").orElseThrow());
        assertTrue(registry.isBuiltIn(TerminalColorScheme.light().name()));
    }
}
