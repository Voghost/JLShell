package com.jlshell.ui.view;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.model.ConnectionFormData;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.ConnectionIcons;
import com.jlshell.ui.swing.SwingTheme;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/** One row at every width. A page scroll never changes the selected connection. */
final class ConnectionTypeBar extends JPanel {
    record Choice(ConnectionType type, String label, ConnectionExtensions.Entry extension) {
        String key() {
            return extension == null ? type.name() : extension.provider() + "." + extension.kind().id();
        }

        Icon icon() {
            return ConnectionIcons.protocol(type, extension == null ? "" : extension.kind().id());
        }
    }

    private final JPanel strip = new JPanel(null);
    private final JButton previous, next;
    private final List<Choice> choices = new ArrayList<>();
    private Choice selected;
    private int first, visible;

    ConnectionTypeBar(I18nService i18n, ConnectionFormData initial, List<ConnectionExtensions.Entry> extensions,
                      Consumer<Choice> changed) {
        super(new BorderLayout(4, 0));
        setName("connection-type");
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        strip.setOpaque(false);
        previous = arrow("‹", i18n.get("connection.type.previous"), -1);
        next = arrow("›", i18n.get("connection.type.next"), 1);
        add(previous, BorderLayout.WEST);
        add(strip);
        add(next, BorderLayout.EAST);
        addMouseWheelListener(event -> {
            if (next.isVisible()) scroll(event.getWheelRotation());
        });
        choices.add(new Choice(ConnectionType.SSH, "SSH", null));
        choices.add(new Choice(ConnectionType.TELNET, "Telnet", null));
        choices.add(new Choice(ConnectionType.RSH, "Rsh", null));
        choices.add(new Choice(ConnectionType.SERIAL, i18n.get("connection.type.serial"), null));
        choices.add(new Choice(ConnectionType.LOCAL_SHELL, "Shell", null));
        choices.add(new Choice(ConnectionType.WSL, "WSL", null));
        for (var entry : extensions) choices.add(new Choice(ConnectionType.EXTENSION, entry.kind().label(), entry));
        selected = choices.stream().filter(choice -> choice.type() == initial.connectionType()
                && (choice.extension() == null || choice.extension().options().equals(initial.options())))
                .findFirst().orElse(null);
        if (selected == null) {
            selected = new Choice(ConnectionType.EXTENSION, i18n.get("connection.type.unavailable"), null);
            choices.add(selected);
        }
        var group = new ButtonGroup();
        for (Choice choice : choices) {
            int index = strip.getComponentCount();
            var button = new JToggleButton("", choice.icon(), selected == choice);
            button.putClientProperty("html.disable", true);
            button.setText(choice.label());
            button.putClientProperty("jlshell.ideaForm", false);
            button.putClientProperty("FlatLaf.style", "arc: 12; borderWidth: 0; focusWidth: 1; minimumWidth: 0;"
                    + "background: $JLShell.formBackground; selectedBackground: fade($Component.focusColor,32%);"
                    + "hoverBackground: fade($Component.focusColor,12%)");
            button.setName("connection-type-" + choice.key());
            button.setHorizontalTextPosition(SwingConstants.CENTER);
            button.setVerticalTextPosition(SwingConstants.BOTTOM);
            button.setMargin(new Insets(5, 3, 5, 3));
            button.setFocusable(selected == choice);
            button.setToolTipText(" " + (choice.type() == ConnectionType.LOCAL_SHELL
                    ? i18n.get("connection.type.localShell") : choice.label()));
            button.addActionListener(event -> {
                if (selected == choice) return;
                selected = choice;
                reveal();
                button.requestFocusInWindow();
                changed.accept(choice);
            });
            for (int step : new int[]{-1, 1}) {
                int key = step < 0 ? KeyEvent.VK_LEFT : KeyEvent.VK_RIGHT;
                button.registerKeyboardAction(event -> select(Math.floorMod(index + step, choices.size())),
                        KeyStroke.getKeyStroke(key, 0), WHEN_FOCUSED);
            }
            group.add(button);
            strip.add(button);
        }
        getAccessibleContext().setAccessibleName(i18n.get("connection.type"));
    }

    Choice selected() { return selected; }
    List<Choice> choices() { return List.copyOf(choices); }
    void select(int index) { ((AbstractButton) strip.getComponent(index)).doClick(0); }

    private JButton arrow(String text, String hint, int direction) {
        var arrow = new JButton(text);
        arrow.setFont(arrow.getFont().deriveFont(22f));
        arrow.setToolTipText(hint);
        arrow.getAccessibleContext().setAccessibleName(hint);
        arrow.putClientProperty("jlshell.ideaForm", false);
        arrow.putClientProperty("JButton.buttonType", "toolBarButton");
        arrow.setPreferredSize(new Dimension(28, 32));
        arrow.addActionListener(event -> scroll(direction * Math.max(1, visible - 1)));
        return arrow;
    }

    private void scroll(int delta) {
        first = Math.clamp(first + delta, 0, choices.size() - visible);
        layoutChoices();
        repaint();
    }

    private void reveal() {
        int index = choices.indexOf(selected);
        if (visible == 0) return;
        if (index < first) first = index;
        if (index >= first + visible) first = index - visible + 1;
        layoutChoices();
    }

    @Override public Dimension getPreferredSize() {
        int height = 50;
        for (var button : strip.getComponents()) height = Math.max(height, button.getPreferredSize().height);
        return new Dimension(0, height + 8);
    }

    @Override public void doLayout() {
        int cell = 56;
        for (var button : strip.getComponents()) cell = Math.max(cell, button.getPreferredSize().width);
        boolean overflow = (cell + 4) * choices.size() > getWidth() - 4;
        previous.setVisible(overflow);
        next.setVisible(overflow);
        super.doLayout();
        int count = Math.clamp((strip.getWidth() + 4) / (cell + 4), 1, choices.size());
        if (visible == count) layoutChoices();
        else {
            visible = count;
            first = Math.min(first, choices.size() - visible);
            reveal();
        }
    }

    // Show whole buttons only. Distribute rounding across the row on fractional scales.
    private void layoutChoices() {
        int selectedIndex = choices.indexOf(selected);
        int focus = selectedIndex >= first && selectedIndex < first + visible ? selectedIndex : first;
        for (int i = 0; i < choices.size(); i++) {
            var button = strip.getComponent(i);
            boolean shown = i >= first && i < first + visible;
            button.setVisible(shown);
            button.setFocusable(i == focus);
            if (shown) {
                int x = (i - first) * (strip.getWidth() + 4) / visible;
                int end = (i - first + 1) * (strip.getWidth() + 4) / visible;
                button.setBounds(x, 0, end - x - 4, strip.getHeight());
            }
        }
        previous.setEnabled(first > 0);
        next.setEnabled(first + visible < choices.size());
    }

    @Override protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        var brush = (Graphics2D) g.create();
        try {
            brush.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            brush.setColor(SwingTheme.color("formBackground"));
            brush.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
        } finally {
            brush.dispose();
        }
    }
}
