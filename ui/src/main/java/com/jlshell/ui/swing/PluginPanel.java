package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.SystemInfo;
import java.awt.Graphics;
import java.awt.LayoutManager;
import javax.swing.JPanel;

/** Keep the plugin's own components, UI delegates and input handling intact. */
class PluginPanel extends JPanel {
    private boolean pluginContent;

    PluginPanel(LayoutManager layout) {
        this(layout, true);
    }

    PluginPanel(LayoutManager layout, boolean pluginContent) {
        super(layout);
        this.pluginContent = pluginContent;
    }

    final void setPluginContent(boolean enabled) {
        pluginContent = enabled;
    }

    final boolean hasPluginContent() {
        return pluginContent;
    }

    // Dirty regions from opaque descendants must also pass through the text renderer.
    @Override protected boolean isPaintingOrigin() {
        return pluginContent && SystemInfo.isWindows;
    }

    @Override protected void paintChildren(Graphics g) {
        super.paintChildren(pluginContent && SystemInfo.isWindows ? WindowsGlassText.plugin(this, g) : g);
    }
}
