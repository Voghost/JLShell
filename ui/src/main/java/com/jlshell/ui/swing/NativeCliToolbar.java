package com.jlshell.ui.swing;

import com.jlshell.terminal.service.TerminalViewHandle;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.idea.IdeaListPopup;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

/** A host-owned picker. Neither selecting a row nor showing the terminal writes to the PTY. */
public final class NativeCliToolbar extends JPanel {
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,39}");
    private static final int MAX_COMMANDS = 128;

    public record Command(String name, String detail) {
        public Command {
            if (!name.isEmpty() && !NAME.matcher(name).matches()) throw new IllegalArgumentException("Invalid CLI command");
            if (detail.length() > 96) detail = detail.substring(0, 96);
            if (detail.codePoints().anyMatch(c -> c == '<' || c == '>' || Character.isISOControl(c)
                    || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE
                    || Character.getType(c) == Character.LINE_SEPARATOR || Character.getType(c) == Character.PARAGRAPH_SEPARATOR)) {
                detail = "";
            }
        }

        String slash() { return "/" + name; }
    }

    /** The plugin sets this property only for the duration of the synchronous launch callback. */
    public static List<Command> snapshot(JComponent source) {
        var result = new ArrayList<Command>();
        if (source.getClientProperty("jlshell.nativeCli.commands.v1") instanceof Map<?, ?> commands) {
            int examined = 0;
            for (var item : commands.entrySet()) {
                if (++examined > MAX_COMMANDS) break;
                if (item.getKey() instanceof String name && NAME.matcher(name).matches()
                        && item.getValue() instanceof String detail) result.add(new Command(name, detail));
            }
        }
        return result.isEmpty() ? List.of(new Command("", "")) : List.copyOf(result);
    }

    public static JComponent wrap(TerminalViewHandle terminal, List<Command> commands, I18nService i18n, Runnable back) {
        var content = new JPanel(new BorderLayout()) {
            @Override public boolean requestFocusInWindow() {
                terminal.requestFocus();
                return true;
            }
        };
        content.setOpaque(false);
        var bar = new NativeCliToolbar(commands, i18n, back, slash -> {
            terminal.sendStringToTerminal(slash);
            terminal.requestFocus();
        });
        content.add(bar, BorderLayout.NORTH);
        content.add(terminal.component(), BorderLayout.CENTER);
        return content;
    }

    private final List<Command> commands;
    private final I18nService i18n;
    private final JButton choose = new JButton();
    private final JButton insert = new JButton();
    private final JButton back = new JButton(new WorkbenchIcon(WorkbenchIcon.Kind.CHAT));
    private final JLabel hint = new JLabel();
    private final JLabel detail = new JLabel();
    private Command selected;
    private IdeaListPopup popup;

    NativeCliToolbar(List<Command> commands, I18nService i18n, Runnable openAgent, Consumer<String> input) {
        super(null);
        this.commands = commands;
        this.i18n = i18n;
        setName("nativeCli.tools");
        setOpaque(false);
        setBorder(SwingTheme.border(0, 0, 1, 0));
        back.setName("nativeCli.back");
        back.putClientProperty("JButton.buttonType", "toolBarButton");
        back.setToolTipText(i18n.get("nativeCli.back"));
        back.getAccessibleContext().setAccessibleName(back.getToolTipText());
        back.addActionListener(e -> openAgent.run());
        choose.setName("nativeCli.choose");
        choose.setText(i18n.get("nativeCli.choose"));
        choose.getAccessibleContext().setAccessibleName(choose.getText());
        choose.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.CHEVRON_DOWN));
        choose.setHorizontalTextPosition(SwingConstants.LEADING);
        choose.putClientProperty("JButton.buttonType", "toolBarButton");
        choose.setVisible(commands.size() > 1);
        choose.addActionListener(e -> showCommands());
        insert.setName("nativeCli.insert");
        insert.setMargin(new Insets(2, 8, 2, 8));
        insert.addActionListener(e -> input.accept(selected.slash()));
        hint.setText(i18n.get("nativeCli.hint"));
        hint.putClientProperty("JLShell.secondaryForeground", true);
        hint.setForeground(SwingTheme.color("secondary"));
        add(choose);
        add(insert);
        add(hint);
        add(detail);
        add(back);
        select(commands.getFirst());
    }

    private void select(Command command) {
        selected = command;
        insert.setText(i18n.get("nativeCli.insert", command.slash()));
        insert.setToolTipText(insert.getText() + " · " + hint.getText());
        insert.getAccessibleContext().setAccessibleDescription(hint.getText());
        detail.setText(command.detail());
        choose.setToolTipText(command.slash() + "  " + command.detail());
        revalidate();
        repaint();
    }

    List<IdeaListPopup.Row> rows() {
        return commands.stream().map(command -> new IdeaListPopup.Row(command.slash(), command.detail(),
                command == selected ? new WorkbenchIcon(WorkbenchIcon.Kind.CHECK) : null,
                null, null, true, List.of(), () -> select(command))).toList();
    }

    private void showCommands() {
        if (popup != null) popup.setVisible(false);
        popup = new IdeaListPopup(rows(), i18n.get("nativeCli.search"), i18n.get("nativeCli.empty"), null);
        popup.show(choose, 0, choose.getHeight() + 4);
    }

    @Override public void removeNotify() {
        if (popup != null) {
            popup.setVisible(false);
            popup = null;
        }
        super.removeNotify();
    }

    @Override public Dimension getPreferredSize() {
        return new Dimension(0, Math.max(28, Math.max(choose.getPreferredSize().height, insert.getPreferredSize().height)) + 8);
    }

    @Override public void doLayout() {
        int height = getHeight() - 8;
        int right = Math.max(8, getWidth() - 8 - height);
        back.setBounds(right, 4, height, height);
        int x = 8;
        if (choose.isVisible()) {
            boolean compact = getWidth() < 300;
            choose.setText(compact ? null : choose.getAccessibleContext().getAccessibleName());
            int width = compact ? height : choose.getPreferredSize().width;
            choose.setBounds(x, 4, width, height);
            x += width + 8;
        }
        int insertWidth = Math.min(insert.getPreferredSize().width, Math.max(0, right - x - 8));
        insert.setBounds(x, 4, insertWidth, height);
        x += insertWidth + 8;
        int hintWidth = hint.getPreferredSize().width;
        if (x + hintWidth + 8 <= right) {
            hint.setBounds(x, 4, hintWidth, height);
            x += hintWidth + 16;
        } else hint.setBounds(0, 0, 0, 0);
        detail.setBounds(x, 4, Math.max(0, right - x - 8), height);
    }
}
