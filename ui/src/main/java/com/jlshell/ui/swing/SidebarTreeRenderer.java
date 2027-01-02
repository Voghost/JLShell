package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.model.SidebarItem;
import java.awt.*;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;

/** One reusable renderer. Protocol text never replaces the OS icon or a user tag. */
final class SidebarTreeRenderer extends DefaultTreeCellRenderer {
    private final JTree tree;
    private final Map<String, ConnectionProfile> profiles;
    private final Map<String, SidebarProtocol> protocols;
    private final Map<String, ConnectionSystem> systems;
    private final Function<String, Icon> icon;
    private final Icon folderIcon = new WorkbenchIcon(WorkbenchIcon.Kind.FOLDER);
    private final Border rowBorder = BorderFactory.createEmptyBorder(2, 0, 2, 4);
    private final SidebarLayout layout;
    private SidebarItem item;
    private SidebarProtocol protocol;
    private List<String> tags = List.of();
    private String detail;
    private Font base, small;
    private Border detailBorder;
    private int lineHeight, extraHeight;

    SidebarTreeRenderer(JTree tree, SidebarLayout layout, Map<String, ConnectionProfile> profiles,
                        Map<String, SidebarProtocol> protocols, Map<String, ConnectionSystem> systems,
                        Function<String, Icon> icon) {
        this.tree = tree;
        this.layout = layout;
        this.profiles = profiles;
        this.protocols = protocols;
        this.systems = systems;
        this.icon = icon;
        putClientProperty("html.disable", true);
        setIconTextGap(6);
        if (SystemInfo.isWindows) setUI(new WindowsTreeLabelUI(tree));
        updateMetrics();
    }

    @Override public void updateUI() {
        super.updateUI();
        if (SystemInfo.isWindows && tree != null) setUI(new WindowsTreeLabelUI(tree));
    }

    private void updateMetrics() {
        if (base == tree.getFont()) return;
        base = tree.getFont();
        small = base.deriveFont((float) Math.max(10, Math.round(base.getSize2D() * .84f)));
        int line = tree.getFontMetrics(base).getHeight();
        lineHeight = SystemInfo.isWindows ? Math.max(28, line + 10) : Math.max(24, line + 8);
        extraHeight = tree.getFontMetrics(small).getHeight() + 2;
        detailBorder = BorderFactory.createEmptyBorder(2, 0, 2 + extraHeight, 4);
    }

    int rowHeight() {
        updateMetrics();
        return layout == SidebarLayout.DETAIL ? 0 : lineHeight;
    }

    @Override public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected,
                                                           boolean expanded, boolean leaf, int row, boolean focus) {
        updateMetrics();
        var node = (DefaultMutableTreeNode) value;
        Object data = node.getUserObject();
        item = data instanceof SidebarItem entry ? entry : null;
        boolean heading = data instanceof SidebarTree.Group;
        String name = data instanceof SidebarTree.Group group ? group.protocol().label() + "   " + node.getChildCount()
                : item == null ? "" : item.displayName();
        super.getTreeCellRendererComponent(tree, name, selected, expanded, leaf, row, focus);
        setFont(heading ? small : base);
        if (heading && !selected) setForeground(SwingTheme.color("secondary"));
        setBackgroundNonSelectionColor(null);
        tags = List.of();
        protocol = null;
        detail = null;
        if (item instanceof SidebarItem.ConnectionItem connection) {
            setIcon(icon.apply(connection.id()));
            var profile = profiles.get(connection.id());
            protocol = protocols.get(connection.id());
            if (profile != null) {
                tags = profile.tags();
                if (layout == SidebarLayout.DETAIL && protocol != null) detail = protocol.describe(profile, false);
            }
        } else setIcon(item == null ? null : folderIcon);
        setBorder(detail == null ? rowBorder : detailBorder);
        return this;
    }

    @Override public Dimension getPreferredSize() {
        Dimension size = super.getPreferredSize();
        FontMetrics fm = getFontMetrics(small);
        for (int i = 0; i < Math.min(2, tags.size()); i++) size.width += fm.stringWidth(tags.get(i)) + 18;
        size.height = lineHeight;
        if (detail != null) {
            size.width = Math.max(size.width, textStart() + fm.stringWidth(detail) + 4);
            size.height += extraHeight;
        }
        return size;
    }

    private int textStart() { return getIcon() == null ? 0 : getIcon().getIconWidth() + getIconTextGap(); }

    // At deep indentation keep the name readable, even if a plugin supplies a very long kind.
    private int reserve(int available, SidebarProtocol kind) {
        int width = tree.getFontMetrics(small).stringWidth(kind.label()) + 12;
        return available - width >= 22 + 2 * base.getSize() ? width : 0;
    }

    @Override public void setBounds(int x, int y, int width, int height) {
        if (tree != null && tree.getWidth() > 0 && x >= 0) {
            int available = tree.getWidth() - tree.getInsets().right - x;
            if (layout == SidebarLayout.COMPACT && protocol != null) available -= reserve(available, protocol);
            width = Math.min(width, Math.max(0, available));
        }
        super.setBounds(x, y, width, height);
    }

    /** Paint in tree coordinates so resizing doesn't invalidate thousands of cached row widths. */
    void paintRowEnds(Graphics graphics) {
        if (layout == SidebarLayout.DETAIL || tree.getRowCount() == 0) return;
        updateMetrics();
        var g = ConnectionUi.smooth(graphics);
        try {
            g.setFont(small);
            FontMetrics fm = tree.getFontMetrics(small);
            Rectangle clip = g.getClipBounds();
            int right = tree.getWidth() - tree.getInsets().right;
            int first = tree.getClosestRowForLocation(0, clip.y);
            for (int row = Math.max(0, first); row < tree.getRowCount(); row++) {
                var path = tree.getPathForRow(row);
                Rectangle b = tree.getPathBounds(path);
                if (b == null || b.y >= clip.y + clip.height) break;
                Object data = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
                if (layout == SidebarLayout.COMPACT && data instanceof SidebarItem.ConnectionItem connection) {
                    var kind = protocols.get(connection.id());
                    if (kind == null || reserve(right - b.x, kind) == 0) continue;
                    g.setColor(tree.isRowSelected(row) ? tree.getForeground() : SwingTheme.color("secondary"));
                    g.drawString(kind.label(), right - 5 - fm.stringWidth(kind.label()),
                            b.y + (b.height - fm.getHeight()) / 2 + fm.getAscent());
                } else if (data instanceof SidebarTree.Group && b.x + b.width + 10 < right) {
                    g.setColor(ConnectionUi.tint(tree.getForeground(), 36));
                    g.drawLine(b.x + b.width + 4, b.y + b.height / 2, right - 5, b.y + b.height / 2);
                }
            }
        } finally { g.dispose(); }
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (tags.isEmpty() && detail == null) return;
        Graphics2D g = ConnectionUi.smooth(graphics);
        try {
            g.setFont(small);
            FontMetrics fm = g.getFontMetrics();
            int x = super.getPreferredSize().width + 3;
            int h = fm.getHeight() + 3, y = (lineHeight - h) / 2;
            for (int i = 0; i < Math.min(2, tags.size()); i++) {
                String tag = tags.get(i);
                int w = fm.stringWidth(tag) + 12;
                if (x + w > getWidth()) break;
                g.setColor(ConnectionUi.tint(ConnectionUi.accent(), 36));
                g.fillRoundRect(x, y, w, h, h, h);
                g.setColor(getForeground());
                g.drawString(tag, x + 6, y + fm.getAscent() + 1);
                x += w + 6;
            }
            if (detail != null) {
                int start = textStart();
                int available = getWidth() - start - 4;
                if (available <= 0) return;
                g.setColor(selected ? getForeground() : SwingTheme.color("secondary"));
                g.drawString(javax.swing.plaf.basic.BasicGraphicsUtils.getClippedString(this, fm, detail, available),
                        start, lineHeight + fm.getAscent() - 1);
            }
        } finally { g.dispose(); }
    }

    // Tooltip HTML is built on hover only, never during normal tree painting.
    @Override public String getToolTipText() {
        if (item == null) return null;
        StringBuilder tip = new StringBuilder("<html><div width='300'>").append(escape(item.displayName()));
        if (item instanceof SidebarItem.ConnectionItem connection) {
            var os = systems.getOrDefault(connection.id(), ConnectionSystem.UNKNOWN);
            if (!os.label().isBlank()) tip.append(" · ").append(escape(os.label()));
            tip.append("<br>").append(escape(connection.summary()));
            if (!tags.isEmpty()) tip.append("<br>#").append(escape(String.join("  #", tags)));
        }
        return tip.append("</div></html>").toString();
    }

    private static String escape(String value) {
        return Objects.toString(value, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
