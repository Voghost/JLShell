package com.jlshell.ui.swing;

import com.jlshell.terminal.support.RefreshableTerminalPanel;
import java.awt.Color;
import java.awt.Component;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import javax.swing.*;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.UIResource;

/** 在 EDT 上让插件的通用布局层透出宿主底色，不改变文字、控件或整个插件的合成透明度。 */
final class PluginGlass extends ContainerAdapter implements HierarchyListener, PropertyChangeListener {
    private static final Object KEY = new Object();
    // 自绘插件通过 Swing 属性选择自行处理材质，宿主不再猜测该子树里哪些底色可以清除。
    private static final String AWARE = "jlshell.plugin.glassAware";
    private static final String ACTIVE = "jlshell.plugin.glassActive";
    private static final String[] SURFACES = {
            "Panel.background", "Viewport.background", "ScrollPane.background", "TextPane.background",
            "List.background", "Tree.background", "TabbedPane.background", "ToolBar.background",
            "JLShell.panel", "JLShell.formBackground"
    };
    private final JComponent page;
    private final Set<JComponent> cleared = Collections.newSetFromMap(new IdentityHashMap<>());
    private JRootPane root;
    private boolean active;
    private Color original, tint;

    private PluginGlass(JComponent page) { this.page = page; }

    static void attach(JComponent page) {
        if (page.getClientProperty(KEY) != null) return;
        var adapter = new PluginGlass(page);
        page.putClientProperty(KEY, adapter);
        page.addHierarchyListener(adapter);
        adapter.bind(page.getRootPane());
    }

    static void detach(JComponent page) {
        if (page.getClientProperty(KEY) instanceof PluginGlass adapter) {
            page.removeHierarchyListener(adapter);
            adapter.bind(null);
            page.putClientProperty(KEY, null);
        }
    }

    @Override public void hierarchyChanged(HierarchyEvent event) {
        if ((event.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0) bind(page.getRootPane());
    }

    private void bind(JRootPane next) {
        if (next == root) return;
        if (root != null) {
            root.removePropertyChangeListener(WorkbenchGlass.STYLE, this);
            root.removePropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, this);
        }
        root = next;
        if (root != null) {
            root.addPropertyChangeListener(WorkbenchGlass.STYLE, this);
            root.addPropertyChangeListener(RefreshableTerminalPanel.BACKDROP_ACTIVE, this);
        }
        sync();
    }

    private void sync() {
        boolean enabled = root != null && WorkbenchGlass.transparency(page) > 0;
        // 滑块拖动时由宿主绘制底层，只有开关变化才需要遍历已有页面。
        if (enabled == active) return;
        active = enabled;
        visit(page, enabled);
        page.repaint();
    }

    @Override public void componentAdded(ContainerEvent event) { visit(event.getChild(), true); }
    @Override public void componentRemoved(ContainerEvent event) { visit(event.getChild(), false); }

    private void visit(Component child, boolean install) {
        // 在编辑器、表格、渲染器及独立绘图组件边界停止，不监听其内部的高频变动。
        if (!(child instanceof JComponent c)) return;
        if (Boolean.TRUE.equals(c.getClientProperty(AWARE))) {
            c.putClientProperty(ACTIVE, install ? Boolean.TRUE : null);
            return;
        }
        boolean leaf = c instanceof JList<?> || c instanceof JTree;
        if (!leaf && !(c instanceof JPanel || c instanceof JScrollPane || c instanceof JViewport
                || c instanceof JSplitPane || c instanceof JTabbedPane || c instanceof JLayeredPane
                || c instanceof JToolBar || c instanceof Box)) return;
        if (install) {
            adapt(c);
            c.addPropertyChangeListener("background", this);
            c.addPropertyChangeListener("opaque", this);
            c.addPropertyChangeListener("UI", this);
            if (!leaf) c.addContainerListener(this);
        } else {
            if (!leaf) c.removeContainerListener(this);
            c.removePropertyChangeListener("background", this);
            c.removePropertyChangeListener("opaque", this);
            c.removePropertyChangeListener("UI", this);
            if (cleared.remove(c)) c.setOpaque(true);
            if (c == page && tint != null) {
                if (c.getBackground() == tint) c.setBackground(original);
                tint = original = null;
            }
        }
        if (!leaf) for (Component item : c.getComponents()) visit(item, install);
    }

    @Override public void propertyChange(PropertyChangeEvent event) {
        if (event.getSource() == root) sync();
        else if (active) adapt((JComponent) event.getSource());
    }

    private void adapt(JComponent c) {
        Color color = c.getBackground();
        if (c == page && tint != null) {
            if (color == tint) color = original;
            else tint = original = null;
        }
        if (!isSurface(color)) {
            // 显式设置的非 UIResource 颜色可能在主题切换后不再是通用底色。
            if (c == page && tint != null) {
                tint = original = null;
                c.setBackground(color);
            }
            if (cleared.remove(c)) c.setOpaque(true);
        } else if (c.isOpaque()) {
            cleared.add(c);
            c.setOpaque(false);
        } else if (c == page && tint == null && c instanceof JPanel && c.getClass() != JPanel.class
                && !cleared.contains(c) && c.isBackgroundSet() && color != null) {
            // 部分插件侧栏即使非 opaque 也会用 getBackground() 自绘整块底板。
            // 仅淡化挂载根，保留内部卡片、选中行和图表的原色及主题更新能力。
            original = color;
            tint = WorkbenchGlass.tint(color, 85);
            if (color instanceof UIResource) tint = new ColorUIResource(tint);
            c.setBackground(tint);
        }
    }

    private static boolean isSurface(Color color) {
        if (color == null) return true;
        for (String key : SURFACES) if (color.equals(UIManager.getColor(key))) return true;
        return false;
    }
}
