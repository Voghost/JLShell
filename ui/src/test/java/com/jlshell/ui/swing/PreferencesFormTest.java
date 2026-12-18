package com.jlshell.ui.swing;

import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class PreferencesFormTest {
    @Test void optInBindsOnceAndDoesNotTakeOverLegacyViews() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#8b5cf6", null, 13);
            JPanel page = new JPanel();
            JButton save = new JButton("Save");
            page.add(save);
            var changed = new AtomicInteger();
            PreferencesForm.bind(page, changed::incrementAndGet);
            assertNull(page.getClientProperty("jlshell.preferences.integrated"));
            assertNull(save.getClientProperty("JButton.buttonType"));
            var result = new CompletableFuture<Boolean>();
            page.putClientProperty("jlshell.preferences.apply", (Supplier<CompletableFuture<Boolean>>) () -> result);
            PreferencesForm.bind(page, changed::incrementAndGet);
            assertEquals(true, page.getClientProperty("jlshell.preferences.integrated"));
            assertEquals("roundRect", save.getClientProperty("JButton.buttonType"));
            page.putClientProperty("jlshell.preferences.dirty", true);
            assertTrue(PreferencesForm.dirty(page));
            var applied = PreferencesForm.apply(page);
            assertFalse(applied.isDone());
            page.putClientProperty("jlshell.preferences.busy", true);
            assertTrue(PreferencesForm.busy(page));
            assertEquals(2, changed.get());
            result.complete(false);
            assertFalse(applied.join());
            assertTrue(PreferencesForm.dirty(page));
        });
    }

    @Test void themeRefreshKeepsSearchAndSettingsActionsAlignedWithWorkbench() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#8b5cf6", null, 13);
            JPanel form = SettingsStyle.footer();
            JButton ok = new JButton("OK");
            ok.putClientProperty("JLShell.primaryAction", true);
            var query = new JTextField();
            WorkbenchControls.search(query, "Search");
            var combo = new JComboBox<>(new String[]{"One"});
            form.add(ok);
            form.add(query);
            form.add(combo);
            SettingsStyle.controls(form);
            SwingTheme.install(AppTheme.LIGHT, "#3574f0", null, 14);
            SwingTheme.update(form);
            assertEquals("roundRect", ok.getClientProperty("JButton.buttonType"));
            assertEquals(UIManager.getColor("Component.focusColor"), ok.getBackground());
            assertEquals(true, query.getClientProperty("JComponent.roundRect"));
            assertNotNull(query.getClientProperty("JTextField.leadingIcon"));
            assertInstanceOf(com.jlshell.ui.swing.idea.IdeaComboBoxUI.class, combo.getUI());
        });
    }
}
