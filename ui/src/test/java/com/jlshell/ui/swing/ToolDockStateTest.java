package com.jlshell.ui.swing;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ToolDockStateTest {
    @Test void restoresIndependentToolsAndSizesWithArbitraryPluginIds() {
        var layout = new ToolDockState();
        layout.positions.put("files", ToolDockState.Anchor.BOTTOM_RIGHT);
        layout.positions.put("plugin:com.example/工具|a:b", ToolDockState.Anchor.BOTTOM_LEFT);
        layout.leftVisible = false; layout.bottomRightVisible = true; layout.rightVisible = true;
        layout.bottomRightSelected = "files"; layout.rightSelected = "plugin:com.example/工具|a:b";
        layout.sidebar = 310; layout.height = 340; layout.width = 450;
        layout.widths.put("plugin:com.example/工具|a:b", 720);
        layout.heights.put("plugin:com.example/工具|a:b", 540);
        var restored = ToolDockState.decode(layout.encode());
        assertEquals(layout.positions, restored.positions);
        assertEquals(layout.widths, restored.widths); assertEquals(layout.heights, restored.heights);
        assertFalse(restored.leftVisible); assertTrue(restored.bottomRightVisible); assertTrue(restored.rightVisible);
        assertEquals(layout.bottomRightSelected,restored.bottomRightSelected); assertEquals(layout.rightSelected,restored.rightSelected);
        assertEquals(310, restored.sidebar); assertEquals(340, restored.height); assertEquals(450, restored.width);
        assertEquals(ToolDockState.Anchor.RIGHT, restored.anchor("plugins"));
    }
    @Test void sqlitePersistsWindowSizeAndIndependentToolOrder(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        try (var source = com.jlshell.data.config.DatabaseFactory.createDataSource("jdbc:sqlite:" + dir.resolve("settings.db"))) {
            var jdbi = com.jlshell.data.config.DatabaseFactory.createJdbi(source);
            com.jlshell.data.config.DatabaseFactory.initSchema(jdbi);
            var settings = new com.jlshell.data.service.JdbiAppSettingsService(jdbi);
            var layout = new ToolDockState();
            layout.sidebar = 330; layout.width = 440; layout.height = 310;
            layout.widths.put("plugin:lazy", 680); layout.heights.put("plugin:lazy", 420);
            layout.positions.put("plugin:lazy", ToolDockState.Anchor.RIGHT);
            layout.positions.put("plugins", ToolDockState.Anchor.RIGHT);
            layout.positions.put("files", ToolDockState.Anchor.BOTTOM_RIGHT);
            layout.positions.put("monitor", ToolDockState.Anchor.BOTTOM_LEFT);
            settings.set(ToolDockState.SETTING, layout.encode());
            settings.set("ui.workspace.windowSize", "1200x750");
            var restored = ToolDockState.decode(new com.jlshell.data.service.JdbiAppSettingsService(jdbi).get(ToolDockState.SETTING).orElseThrow());
            assertEquals(java.util.List.copyOf(layout.positions.keySet()), java.util.List.copyOf(restored.positions.keySet()));
            assertEquals(layout.positions, restored.positions);
            assertEquals(layout.widths, restored.widths); assertEquals(layout.heights, restored.heights);
            assertEquals(330, restored.sidebar); assertEquals(440, restored.width); assertEquals(310, restored.height);
            assertEquals("1200x750", settings.get("ui.workspace.windowSize").orElseThrow());
        }
    }

    @Test void pluginSizesOverrideSharedDefaultsAndUserAdjustmentsRemainIndependent() {
        var state = ToolDockState.decode("1|280|112|380");
        var content = new javax.swing.JPanel();
        content.setPreferredSize(new java.awt.Dimension(870, 620));
        content.setMinimumSize(new java.awt.Dimension(340, 360));
        assertEquals(878, state.preferredSize("plugin:agent", null, content, true, 8));
        assertEquals(652, state.preferredSize("plugin:agent", null, content, false, 32));
        var declared = new com.jlshell.plugin.api.host.HostExtensions.ViewOptions(560, 480, 400, 200,
                com.jlshell.plugin.api.host.HostExtensions.Anchor.RIGHT);
        assertEquals(568, state.preferredSize("plugin:agent", declared, content, true, 8));
        state.widths.put("plugin:agent", 700); state.heights.put("plugin:agent", 500);
        state = ToolDockState.decode(state.encode());
        assertEquals(700, state.preferredSize("plugin:agent", declared, content, true, 8));
        assertEquals(500, state.preferredSize("plugin:agent", declared, content, false, 32));
        assertEquals(568, state.preferredSize("plugin:other", declared, content, true, 8));
        assertEquals(380, state.preferredSize("files", null, content, true, 8));
        state.widths.put("plugin:agent", 180);
        assertEquals(408, state.preferredSize("plugin:agent", declared, content, true, 8));
    }

    @Test void migratesExistingUserSizesWithoutApplyingThemToNewPlugins() {
        var state = ToolDockState.decode("1|280|310|600");
        assertEquals(600, state.widths.get("files"));
        assertEquals(310, state.heights.get("monitor"));
        var options = new com.jlshell.plugin.api.host.HostExtensions.ViewOptions(870, 620, 340, 360,
                com.jlshell.plugin.api.host.HostExtensions.Anchor.RIGHT);
        assertEquals(870, state.preferredSize("plugin:agent", options, null, true, 0));
        assertEquals(620, state.preferredSize("plugin:agent", options, null, false, 0));
        assertTrue(ToolDockState.decode(new ToolDockState().encode()).widths.isEmpty(),
                "Saving default dimensions must not turn them into user overrides");
    }

    @Test void malformedOrFutureLayoutFallsBackToDefaults() {
        for (String value : new String[]{"", "2|invalid", "1|x|200|300", "1|280|260|380|invalid"}) {
            var state = ToolDockState.decode(value);
            assertTrue(state.positions.isEmpty()); assertEquals(280, state.sidebar);
            assertEquals(ToolDockState.Anchor.BOTTOM_LEFT, state.anchor("monitor"));
            assertEquals(ToolDockState.Anchor.RIGHT, state.anchor("files"));
        }
    }
}
