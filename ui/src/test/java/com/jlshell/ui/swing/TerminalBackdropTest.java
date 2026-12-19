package com.jlshell.ui.swing;

import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.AppTheme;
import java.awt.Component;
import java.awt.Container;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
@EnabledOnOs({OS.MAC, OS.WINDOWS})
class TerminalBackdropTest {
    @Test void acceptsDraftAndRemembersTransparencyWhileToggling() throws Exception {
        Locale saved = Locale.getDefault();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var original = TerminalColorScheme.dark();
                var draft = new AtomicReference<>(original);
                var panel = new TerminalGlassSettings(original, new I18nService(Locale.CHINA),
                        value -> draft.set(original.withOpacity(value)));
                var toggle = (JCheckBox) find(panel, "terminal.glass.enabled");
                var slider = (JSlider) find(panel, "terminal.opacity");
                assertFalse(slider.isEnabled());
                toggle.doClick();
                panel.update(draft.get());
                assertTrue(slider.isEnabled());
                slider.setValue(39);
                panel.update(draft.get());
                assertEquals(.61, draft.get().opacity());
                toggle.doClick();
                panel.update(draft.get());
                assertEquals(original, draft.get());
                toggle.doClick();
                assertEquals(.61, draft.get().opacity());
            });
        } finally { Locale.setDefault(saved); }
    }

    @Test void nativeBackdropCanBeRemovedAfterRenamingTheWindow() throws Exception {
        var frame = new AtomicReference<JFrame>();
        var ready = new CompletableFuture<Void>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.DARK, "#8855ff", null, 13);
                var window = new JFrame("Glass test");
                frame.set(window);
                var backdrop = new TerminalBackdrop(window);
                backdrop.prepare(true);
                window.setSize(360, 200);
                window.getRootPane().addPropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, event -> {
                    if (Boolean.TRUE.equals(event.getNewValue())) {
                        window.setTitle("Session test");
                        SwingUtilities.invokeLater(() -> backdrop.update(TerminalColorScheme.dark()));
                    } else if (Boolean.TRUE.equals(event.getOldValue())) ready.complete(null);
                    else ready.completeExceptionally(new AssertionError("Backdrop unavailable"));
                });
                window.setVisible(true);
                backdrop.update(TerminalColorScheme.dark().withOpacity(.65));
            });
            ready.get(10, TimeUnit.SECONDS);
        } finally { SwingUtilities.invokeAndWait(() -> { if (frame.get() != null) frame.get().dispose(); }); }
    }

    private static Component find(Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof Container parent) for (Component child : parent.getComponents()) {
            var match = find(child, name);
            if (match != null) return match;
        }
        return null;
    }
}
