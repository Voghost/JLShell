package com.jlshell.ui.swing;

import com.jlshell.ui.swing.idea.IdeaListPopup;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JToggleButton;

/** The SSH button stays pinned while excess program tools move to a popup. */
final class ProgramToolStripe extends JPanel {
    private static final int SIZE = 30;
    static final int GAP = 4;
    private final JButton overflow = button(WorkbenchIcon.Kind.MORE);
    private List<JToggleButton> shortcuts = List.of();

    ProgramToolStripe() {
        super(null);
        setOpaque(false);
        setName("workspace.programStripe");
        setVisible(false);
        overflow.setName("workspace.programOverflow");
        overflow.addActionListener(event -> {
            var rows = new ArrayList<IdeaListPopup.Row>();
            for (var shortcut : shortcuts) {
                if (!shortcut.isVisible()) rows.add(IdeaListPopup.Row.action(shortcut.getToolTipText(),
                        shortcut.getIcon(), "", null, () -> shortcut.doClick(0)));
            }
            if (!rows.isEmpty()) new IdeaListPopup(rows, 240, false, "", IdeaListPopup.Style.CONTEXT)
                    .show(overflow, overflow.getWidth(), 0);
        });
    }

    void setShortcuts(List<JToggleButton> buttons, String overflowLabel) {
        removeAll();
        shortcuts = List.copyOf(buttons);
        shortcuts.forEach(this::add);
        overflow.setToolTipText(overflowLabel);
        overflow.getAccessibleContext().setAccessibleName(overflowLabel);
        overflow.setVisible(false);
        add(overflow);
        setVisible(!shortcuts.isEmpty());
        revalidate();
        repaint();
    }

    @Override public void doLayout() {
        int slots = Math.max(1, (getHeight() + GAP) / (SIZE + GAP));
        boolean hasOverflow = slots < shortcuts.size();
        int visible = hasOverflow ? slots - 1 : shortcuts.size();
        boolean hiddenSelection = false;
        for (int i = 0; i < shortcuts.size(); i++) {
            var button = shortcuts.get(i);
            button.setVisible(i < visible);
            if (i < visible) button.setBounds(0, i * (SIZE + GAP), getWidth(), SIZE);
            else hiddenSelection |= button.isSelected();
        }
        overflow.setSelected(hiddenSelection);
        overflow.setVisible(hasOverflow);
        if (hasOverflow) overflow.setBounds(0, visible * (SIZE + GAP), getWidth(), SIZE);
    }

    static JButton button(WorkbenchIcon.Kind kind) {
        var button = new JButton(new WorkbenchIcon(kind)) {
            @Override protected void paintComponent(Graphics graphics) {
                paintBackground(this, graphics);
                super.paintComponent(graphics);
            }
        };
        style(button);
        return button;
    }

    static JToggleButton shortcut(WorkbenchIcon icon) {
        var button = new JToggleButton(icon) {
            @Override protected void paintComponent(Graphics graphics) {
                paintBackground(this, graphics);
                super.paintComponent(graphics);
            }
        };
        style(button);
        return button;
    }

    private static void style(AbstractButton button) {
        button.putClientProperty("JLShell.selectedRail", true);
        button.setContentAreaFilled(false);
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setFocusable(false);
        button.setRolloverEnabled(true);
        button.setMargin(new Insets(0, 0, 0, 0));
        button.setPreferredSize(new Dimension(SIZE, SIZE));
    }

    private static void paintBackground(AbstractButton button, Graphics graphics) {
        if (!button.isSelected() && !button.getModel().isRollover()) return;
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(SwingTheme.color(button.isSelected() ? "railSelection" : "railHover"));
            g.fillRoundRect(1, 1, button.getWidth() - 2, button.getHeight() - 2, 8, 8);
        } finally { g.dispose(); }
    }
}
