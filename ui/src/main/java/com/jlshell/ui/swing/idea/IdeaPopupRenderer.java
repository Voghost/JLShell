// Copyright 2000-2024 JetBrains s.r.o. and contributors. Apache-2.0.
// Adapted from GroupedItemsListRenderer.java, GroupedElementsRenderer.java,
// ProjectToolbarWidgetAction.kt / ProjectWidgetRenderer and SettingsEntryPointAction.java.
package com.jlshell.ui.swing.idea;

import com.jlshell.ui.swing.SwingTheme;
import javax.swing.*;
import java.awt.*;

/** IDEA 分组、双行项目条目及快捷键列的渲染结构，动作数据由宿主传入。 */
final class IdeaPopupRenderer implements ListCellRenderer<IdeaListPopup.Row> {
    private final boolean reserveIcons;
    private final IdeaListPopup.Style style;
    IdeaPopupRenderer(boolean reserveIcons) { this(reserveIcons, IdeaListPopup.Style.LIST); }
    IdeaPopupRenderer(boolean reserveIcons, IdeaListPopup.Style style) { this.reserveIcons = reserveIcons; this.style = style; }
    @Override
    public Component getListCellRendererComponent(JList<? extends IdeaListPopup.Row> list, IdeaListPopup.Row row,
                                                   int index, boolean selected, boolean focus) {
        boolean switcher = style == IdeaListPopup.Style.SWITCHER;
        boolean detail = row.detail() != null && !row.detail().isBlank();
        boolean checked = row.children().isEmpty() && "✓".equals(row.shortcut());
        JPanel lines = new JPanel(new BorderLayout(0, switcher ? 1 : 4));
        lines.setOpaque(false);
        JLabel name = new JLabel();
        name.putClientProperty("html.disable", true);
        name.setText(row.title());
        name.setForeground(row.enabled() ? list.getForeground() : SwingTheme.color("secondary"));
        name.setFont(switcher && checked ? list.getFont().deriveFont(Font.BOLD) : list.getFont());
        lines.add(name, detail ? BorderLayout.NORTH : BorderLayout.CENTER);
        if (detail) {
            JLabel description = new JLabel();
            description.putClientProperty("html.disable", true);
            description.setText(row.detail());
            description.setFont(list.getFont().deriveFont(Math.max(11f, list.getFont().getSize2D() - 1)));
            description.setForeground(SwingTheme.color("secondary"));
            lines.add(description, BorderLayout.SOUTH);
        }
        JPanel content = new JPanel(new BorderLayout(switcher ? 10 : style == IdeaListPopup.Style.CONTEXT ? 8 : 6, 0));
        content.setOpaque(false);
        int side = style == IdeaListPopup.Style.CONTEXT && reserveIcons ? 12 : 16;
        int padding = switcher ? 7 : row.detail() == null ? 0 : 6;
        content.setBorder(BorderFactory.createEmptyBorder(padding, side, padding, side));
        JLabel icon = new JLabel(row.icon());
        int iconSize = switcher ? 28 : row.detail() == null ? 16 : 24;
        icon.setPreferredSize(new Dimension(iconSize, iconSize));
        icon.setVerticalAlignment(switcher || row.detail() == null ? SwingConstants.CENTER : SwingConstants.TOP);
        if (reserveIcons || row.icon() != null) content.add(icon, BorderLayout.WEST);
        content.add(lines, BorderLayout.CENTER);
        JLabel trailing = new JLabel(!row.children().isEmpty() ? "›" : checked ? "" : row.shortcut());
        if (checked) trailing.setIcon(new com.jlshell.ui.swing.WorkbenchIcon(com.jlshell.ui.swing.WorkbenchIcon.Kind.CHECK));
        trailing.setFont(list.getFont());
        trailing.setForeground(SwingTheme.color("secondary"));
        if (switcher) trailing.setPreferredSize(new Dimension(16, 16));
        else trailing.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 0));
        content.add(trailing, BorderLayout.EAST);
        SelectablePanel item = SelectablePanel.wrap(content, list.getBackground());
        item.setOpaque(false);
        if (!switcher && row.detail() == null) item.preferredHeight = Math.max(24,
                list.getFontMetrics(list.getFont()).getHeight() + (style == IdeaListPopup.Style.CONTEXT ? 8 : 4));
        if (switcher || style == IdeaListPopup.Style.CONTEXT) {
            item.selectionInsets = new Insets(1, 6, 1, 6);
            item.selectionArc = switcher ? 14 : 10;
            if (selected && row.enabled()) {
                Color accent = UIManager.getColor("Component.focusColor");
                item.selectionColor = accent == null ? SwingTheme.color("popupSelection")
                        : new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 48);
            }
        } else {
            int inset = 8;
            item.selectionArc = inset;
            item.selectionInsets = new Insets(0, inset, 0, inset);
            item.selectionColor = selected && row.enabled() ? SwingTheme.color("popupSelection") : null;
        }
        item.getAccessibleContext().setAccessibleName(row.title());
        if (row.group() == null) return item;
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.setBackground(list.getBackground());
        var separator = new IdeaGroupHeaderSeparator(row.group(), index == 0, list.getFont());
        wrapper.add(separator, BorderLayout.NORTH);
        wrapper.add(item, BorderLayout.CENTER);
        return wrapper;
    }
}
