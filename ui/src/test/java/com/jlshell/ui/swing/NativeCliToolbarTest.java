package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeCliToolbarTest {
    private static final String PROPERTY = "jlshell.nativeCli.commands.v1";

    @Test
    void snapshotPreservesSelectionAndLimitsUntrustedData() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var source = new JPanel();
            var items = new LinkedHashMap<Object, Object>();
            for (String key : List.of("run\n", "/test", "mcp x", "a;b", "a\u001b[1m", "9", "X", "a".repeat(41))) {
                items.put(key, "invalid");
            }
            items.put("help", 123);
            items.put("mcp", "selected");
            items.put("add-dir", "<html><img src='unsafe'>");
            items.put("review", "text\nnext");
            items.put("init", "x".repeat(200));
            source.putClientProperty(PROPERTY, items);
            var commands = NativeCliToolbar.snapshot(source);
            source.putClientProperty(PROPERTY, null);
            items.clear();
            assertEquals(List.of("/mcp", "/add-dir", "/review", "/init"),
                    commands.stream().map(NativeCliToolbar.Command::slash).toList());
            assertEquals("selected", commands.getFirst().detail());
            assertEquals("", commands.get(1).detail());
            assertEquals("", commands.get(2).detail());
            assertEquals(96, commands.getLast().detail().length());
            assertEquals("/", NativeCliToolbar.snapshot(source).getFirst().slash());
            for (int i = 0; i < 200; i++) items.put("cmd" + i, "command");
            source.putClientProperty(PROPERTY, items);
            assertEquals(128, NativeCliToolbar.snapshot(source).size());
        });
    }

    @Test
    void changingSelectionNeverTypesAndOnlyInsertWritesOneLiteralCommand() throws Exception {
        var oldLocale = Locale.getDefault();
        try {
            SwingUtilities.invokeAndWait(() -> {
                var output = new ArrayList<String>();
                var back = new AtomicBoolean();
                var toolbar = new NativeCliToolbar(List.of(
                        new NativeCliToolbar.Command("mcp", "MCP"),
                        new NativeCliToolbar.Command("add-dir", "Folder")),
                        new I18nService(Locale.SIMPLIFIED_CHINESE), () -> back.set(true), output::add);
                JButton insert = button(toolbar, "nativeCli.insert");
                assertEquals("插入 /mcp", insert.getText());
                toolbar.rows().getLast().action().run();
                assertEquals("插入 /add-dir", insert.getText());
                assertTrue(output.isEmpty());
                for (int width : new int[]{900, 220, 420}) {
                    toolbar.setSize(width, toolbar.getPreferredSize().height);
                    toolbar.doLayout();
                    assertTrue(insert.getWidth() > 70);
                    assertTrue(button(toolbar, "nativeCli.choose").getWidth() >= 28);
                    assertFalse(insert.getBounds().intersects(button(toolbar, "nativeCli.back").getBounds()));
                }
                insert.doClick(0);
                button(toolbar, "nativeCli.back").doClick(0);
                assertTrue(back.get());
                assertEquals(List.of("/add-dir"), output);
            });
        } finally {
            Locale.setDefault(oldLocale);
        }
    }

    private static JButton button(NativeCliToolbar toolbar, String name) {
        return (JButton) Arrays.stream(toolbar.getComponents()).filter(c -> name.equals(c.getName())).findFirst().orElseThrow();
    }
}
