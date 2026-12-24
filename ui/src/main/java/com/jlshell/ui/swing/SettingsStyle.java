package com.jlshell.ui.swing;

import javax.swing.*;
import java.awt.*;

/** Common section, spacing and action hierarchy for the preferences window. */
final class SettingsStyle {
    private SettingsStyle() {}

    static void page(JComponent body) {
        body.setBorder(BorderFactory.createEmptyBorder(16, 24, 24, 24));
    }

    static JPanel surface(JComponent content) {
        JPanel panel = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics graphics) {
                var g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(SwingTheme.color("headerHover"));
                    g.fillRoundRect(0, 0, getWidth(), getHeight(), 18, 18);
                    g.setColor(SwingTheme.color("headerPressed"));
                    g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 18, 18);
                } finally { g.dispose(); }
            }
        };
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        panel.add(content);
        return panel;
    }

    static JScrollPane insetScroll(JComponent view) {
        var scroll = new JScrollPane(view);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        view.setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return scroll;
    }

    static JPanel choice(JComponent content, boolean selected) {
        content.setOpaque(false);
        var row = com.jlshell.ui.swing.idea.SelectablePanel.wrap(content, SwingTheme.color("panel"));
        row.setOpaque(false);
        row.selectionArc = 12;
        row.selectionInsets = new Insets(2, 0, 2, 0);
        row.selectionColor = selected ? SwingTheme.color("tabSelection") : null;
        row.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        return row;
    }

    static JPanel section(String title) {
        var header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        header.setAlignmentX(Component.LEFT_ALIGNMENT);
        var label = new JLabel(title);
        label.setName("settings-section-" + title);
        label.setFont(label.getFont().deriveFont(Font.BOLD, label.getFont().getSize2D() + 1));
        header.add(label, BorderLayout.WEST);
        var rule = new JPanel(new GridBagLayout());
        rule.setOpaque(false);
        var c = new GridBagConstraints();
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        rule.add(new JSeparator(), c);
        header.add(rule);
        followMetrics(label, () -> header.setMaximumSize(new Dimension(Integer.MAX_VALUE, header.getPreferredSize().height)));
        return header;
    }

    // These dimensions are explicit, so invalidating a layout alone cannot refresh them.
    static void followMetrics(JComponent control, Runnable measure) {
        measure.run();
        if (!com.formdev.flatlaf.util.SystemInfo.isWindows) return;
        java.beans.PropertyChangeListener resize = event -> {
            if (control.getFont() != null && control.getUI() != null) measure.run();
        };
        control.addPropertyChangeListener("font", resize);
        control.addPropertyChangeListener("graphicsConfiguration", resize);
    }

    static <T extends JComponent> T secondary(T text) {
        text.putClientProperty("JLShell.secondaryForeground", true);
        text.setForeground(SwingTheme.color("secondary"));
        return text;
    }

    static void controls(Component root) {
        if (root instanceof JComponent jc && Boolean.FALSE.equals(jc.getClientProperty("jlshell.ideaForm"))) return;
        if (root instanceof JScrollPane scroll) {
            Component view = scroll.getViewport().getView();
            if (view != null) controls(view);
            if (scroll.getBorder() instanceof com.formdev.flatlaf.ui.FlatScrollPaneBorder
                    && !(view instanceof javax.swing.text.JTextComponent)) {
                scroll.putClientProperty("FlatLaf.style", java.util.Map.of("arc", UIManager.getInt("Component.arc"),
                        "focusWidth", 0, "innerFocusWidth", 0f));
            }
            return;
        }
        if (root instanceof JList<?> || root instanceof JTable || root instanceof JTree) return;
        if (root instanceof JLabel label) WindowsLabelUI.installCanvasLabel(label);
        if (root instanceof JButton button) {
            String type = (String) button.getClientProperty("JButton.buttonType");
            if ("toolBarButton".equals(type) || "borderless".equals(type)) return;
            WorkbenchControls.action(button, Boolean.TRUE.equals(button.getClientProperty("JLShell.primaryAction")));
        } else if (root instanceof JToggleButton toggle && !(root instanceof JCheckBox || root instanceof JRadioButton)) {
            toggle.putClientProperty("JButton.buttonType", "roundRect");
            toggle.setMargin(new Insets(5, 12, 5, 12));
            return;
        } else if (root instanceof JTextArea area && !area.isEditable()) {
            if (!area.isOpaque()) secondary(area);
            return;
        } else if (root instanceof JTextField field && field.getClientProperty("JTextField.leadingIcon") != null) {
            return;
        } else if (!(root instanceof JTextField || root instanceof JSpinner || root instanceof JComboBox<?>
                || root instanceof JCheckBox)) {
            if (root instanceof Container parent)
                for (Component child : parent.getComponents()) controls(child);
            return;
        }
        var control = (JComponent) root;
        control.putClientProperty("jlshell.settingsControl", true);
        IdeaFormStyle.apply(control);
    }

    // Top-level scroll panes use the workbench canvas. Only nested lists and editors get a frame.
    static JScrollPane scroll(JComponent body) {
        var scroll = new JScrollPane(new Content(body));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        return scroll;
    }

    private static final class Content extends JPanel implements Scrollable {
        Content(JComponent body) { super(new BorderLayout()); setOpaque(false); add(body, BorderLayout.NORTH); }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle r, int axis, int direction) { return 18; }
        public int getScrollableBlockIncrement(Rectangle r, int axis, int direction) { return Math.max(18, r.height - 18); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }

    static JPanel row(Component... items) {
        var row = new JPanel(new WrappingRows());
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(0, -6, 0, 0));
        for (var item : items) row.add(item);
        return row;
    }

    private static final class WrappingRows extends FlowLayout {
        WrappingRows() { super(FlowLayout.LEFT, 6, 2); setAlignOnBaseline(true); }
        @Override public Dimension preferredLayoutSize(Container target) {
            int width = target.getWidth();
            if (width <= 0 && target.getParent() != null) width = target.getParent().getWidth();
            if (width <= 0) return super.preferredLayoutSize(target);
            Insets insets = target.getInsets();
            int available = Math.max(1, width - insets.left - insets.right - 2 * getHgap());
            int x = 0, height = 0, lineHeight = 0;
            for (Component child : target.getComponents()) {
                if (!child.isVisible()) continue;
                Dimension d = child.getPreferredSize();
                if (x > 0 && x + getHgap() + d.width > available) {
                    height += lineHeight + getVgap();
                    x = lineHeight = 0;
                }
                x += (x == 0 ? 0 : getHgap()) + d.width;
                lineHeight = Math.max(lineHeight, d.height);
            }
            return new Dimension(width, height + lineHeight + getVgap() * 2 + insets.top + insets.bottom);
        }
    }

    static JPanel footer() {
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 7));
        footer.setBorder(BorderFactory.createCompoundBorder(SwingTheme.border(1, 0, 0, 0),
                BorderFactory.createEmptyBorder(2, 8, 2, 16)));
        return footer;
    }
}
