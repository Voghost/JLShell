package com.jlshell.ui.swing;

import com.jlshell.ui.swing.SidebarSort.Field;
import com.jlshell.ui.swing.SidebarSort.Rule;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.jlshell.ui.swing.ConnectionUi.panel;

/** A private draft keeps Cancel, Escape and closing the window free of side effects. */
final class SidebarSortDialog extends JPanel {
    private final Function<String, String> text;
    private final List<Rule> draft;
    private final JPanel rows = panel(new GridLayout(0, 1, 0, 8));
    private final List<JComboBox<Choice>> fields = new ArrayList<>();
    private final JButton addRule = new JButton();

    static void show(Window owner, SidebarSort initial, boolean grouped, Function<String, String> text,
                     Consumer<SidebarSort> apply) {
        var dialog = new SwingModalDialog(owner, text.apply("sidebar.sort.multi"));
        dialog.setName("jlshell.sidebar.sort");
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setResizable(false);
        var body = SwingDialogChrome.configureForm(dialog);
        var editor = new SidebarSortDialog(initial, grouped, text);
        body.add(editor, BorderLayout.CENTER);

        var footer = SettingsStyle.footer();
        var cancel = new JButton(text.apply("dialog.cancel"));
        cancel.setName("dialog.cancel");
        cancel.addActionListener(event -> dialog.dispose());
        var ok = new JButton(text.apply("dialog.ok"));
        ok.setName("dialog.ok");
        ok.putClientProperty("JLShell.primaryAction", true);
        ok.addActionListener(event -> {
            var result = editor.value();
            dialog.dispose();
            apply.accept(result);
        });
        footer.add(cancel);
        footer.add(ok);
        SettingsStyle.controls(footer);
        body.add(footer, BorderLayout.SOUTH);
        dialog.getRootPane().setDefaultButton(ok);
        dialog.getRootPane().registerKeyboardAction(event -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    SidebarSortDialog(SidebarSort initial, boolean grouped, Function<String, String> text) {
        super(new BorderLayout(0, 12));
        this.text = text;
        draft = new ArrayList<>(initial.rules());
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        var hint = SettingsStyle.secondary(new JLabel(label(grouped ? "groupHint" : "hint")));
        hint.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.INFO));
        hint.setIconTextGap(8);
        add(hint, BorderLayout.NORTH);
        add(rows);
        addRule.setName("sidebar.sort.add");
        addRule.setText(label("add"));
        ConnectionUi.tool(addRule, WorkbenchIcon.Kind.ADD);
        addRule.addActionListener(event -> {
            Field next = unused().iterator().next();
            draft.add(new Rule(next, next == Field.MODIFIED));
            rebuild(draft.size() - 1);
        });
        var actions = panel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        actions.add(addRule);
        add(actions, BorderLayout.SOUTH);
        rebuild(-1);
    }

    SidebarSort value() { return new SidebarSort(List.copyOf(draft)); }

    private String label(String key) { return text.apply("sidebar.sort." + key); }

    @Override public Dimension getPreferredSize() {
        var size = super.getPreferredSize();
        size.width = Math.max(448, size.width);
        return size;
    }

    private EnumSet<Field> unused() {
        var remaining = EnumSet.allOf(Field.class);
        draft.forEach(rule -> remaining.remove(rule.field()));
        return remaining;
    }

    private void rebuild(int focus) {
        rows.removeAll();
        fields.clear();
        if (draft.isEmpty()) rows.add(SettingsStyle.secondary(new JLabel(label("manual"))));
        for (int i = 0; i < draft.size(); i++) rows.add(row(i));
        addRule.setEnabled(!unused().isEmpty());
        IdeaFormStyle.applyTree(rows);
        rows.revalidate();
        rows.repaint();
        if (isShowing()) {
            Window window = SwingUtilities.getWindowAncestor(this);
            window.pack();
            Rectangle screen = window.getGraphicsConfiguration().getBounds();
            int bottom = screen.y + screen.height - 48;
            if (window.getY() + window.getHeight() > bottom)
                window.setLocation(window.getX(), Math.max(screen.y, bottom - window.getHeight()));
            if (fields.isEmpty()) addRule.requestFocusInWindow();
            else fields.get(Math.min(focus, fields.size() - 1)).requestFocusInWindow();
        }
    }

    private JPanel row(int i) {
        var line = panel(new BorderLayout(8, 0));
        var number = SettingsStyle.secondary(new JLabel(String.valueOf(i + 1), SwingConstants.CENTER));
        number.setPreferredSize(new Dimension(20, number.getPreferredSize().height));
        line.add(number, BorderLayout.WEST);

        var inputs = panel(new GridLayout(1, 2, 8, 0));
        var field = new JComboBox<>(choices(i));
        fields.add(field);
        field.setName("sidebar.sort.field." + i);
        field.getAccessibleContext().setAccessibleName(label("field") + " " + (i + 1));
        var direction = new JComboBox<>(directions(draft.get(i)));
        direction.setName("sidebar.sort.direction." + i);
        direction.getAccessibleContext().setAccessibleName(label("direction") + " " + (i + 1));
        field.addActionListener(event -> {
            Field next = ((Choice) field.getSelectedItem()).field();
            if (draft.get(i).field() == next) return;
            var rule = new Rule(next, next == Field.MODIFIED || draft.get(i).descending());
            draft.set(i, rule);
            direction.setModel(directions(rule));
            // Keep the active combo mounted while its popup is handling selection.
            for (int j = 0; j < fields.size(); j++) if (j != i) fields.get(j).setModel(choices(j));
        });
        direction.addActionListener(event -> draft.set(i, new Rule(draft.get(i).field(), direction.getSelectedIndex() == 1)));
        inputs.add(field);
        inputs.add(direction);
        line.add(inputs);

        var tools = panel(new GridLayout(1, 3, 4, 0));
        tools.add(action("up", i, "↑", i > 0, () -> moveRule(i, i - 1)));
        tools.add(action("down", i, "↓", i + 1 < draft.size(), () -> moveRule(i, i + 1)));
        tools.add(action("remove", i, null, true, () -> { draft.remove(i); rebuild(i); }));
        line.add(tools, BorderLayout.EAST);
        return line;
    }

    private void moveRule(int from, int to) {
        Collections.swap(draft, from, to);
        rebuild(to);
    }

    private JButton action(String key, int index, String symbol, boolean enabled, Runnable run) {
        var button = new JButton(symbol);
        button.setName("sidebar.sort." + key + "." + index);
        ConnectionUi.tool(button, symbol == null ? WorkbenchIcon.Kind.CLOSE : null);
        button.setMargin(new Insets(0, 0, 0, 0));
        int size = Math.max(32, button.getFontMetrics(button.getFont()).getHeight() + 12);
        button.setPreferredSize(new Dimension(size, size));
        button.setToolTipText(label(key));
        button.getAccessibleContext().setAccessibleName(label(key) + " " + (index + 1));
        button.setEnabled(enabled);
        button.addActionListener(event -> run.run());
        return button;
    }

    private record Choice(Field field, String title) {
        @Override public String toString() { return title; }
    }

    private DefaultComboBoxModel<Choice> choices(int i) {
        var options = unused();
        var selected = draft.get(i).field();
        options.add(selected);
        var model = new DefaultComboBoxModel<Choice>();
        for (Field field : options) {
            var choice = new Choice(field, switch (field) {
                case TYPE -> label("type");
                case NAME -> label("name");
                case TAG -> label("tag");
                case HOST -> text.apply("connection.host");
                case PORT -> text.apply("connection.port");
                case MODIFIED -> label("modified");
            });
            model.addElement(choice);
            if (field == selected) model.setSelectedItem(choice);
        }
        return model;
    }

    private DefaultComboBoxModel<String> directions(Rule rule) {
        boolean time = rule.field() == Field.MODIFIED;
        var choices = new String[]{label(time ? "oldest" : "asc"), label(time ? "newest" : "desc")};
        var model = new DefaultComboBoxModel<>(choices);
        model.setSelectedItem(choices[rule.descending() ? 1 : 0]);
        return model;
    }
}
