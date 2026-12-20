package com.jlshell.ui.view;

import com.jlshell.ui.model.ConnectionTags;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.WorkbenchIcon;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.InputMethodListener;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;

/** 回车只提交当前标签，标签区域最多显示两行，避免挤出下方的连接配置。 */
final class ConnectionTagEditor extends JPanel {
    private final I18nService i18n;
    private final JTextField input = new JTextField(14);
    private final List<String> committed = new ArrayList<>();
    private final Chips chips = new Chips();
    private boolean composing;

    ConnectionTagEditor(I18nService i18n, List<String> initial) {
        super(new BorderLayout(8, 0));
        this.i18n = i18n;
        setOpaque(false);
        var entry = new JPanel(new BorderLayout(8, 0));
        entry.setOpaque(false);
        var label = new JLabel(i18n.get("connection.tags"));
        label.setLabelFor(input);
        entry.add(label, BorderLayout.WEST);
        input.setName("connection-tags");
        input.putClientProperty("jlshell.settingsControl", true);
        input.putClientProperty("JTextField.leadingIcon", new WorkbenchIcon(WorkbenchIcon.Kind.PIN));
        input.putClientProperty("JTextField.placeholderText", i18n.get("connection.tags.placeholder"));
        input.setToolTipText(i18n.get("connection.tags.placeholder"));
        input.addInputMethodListener(new InputMethodListener() {
            @Override public void inputMethodTextChanged(InputMethodEvent event) {
                var text = event.getText();
                composing = text != null && text.getEndIndex() - text.getBeginIndex() > event.getCommittedCharacterCount();
            }
            @Override public void caretPositionChanged(InputMethodEvent event) {}
        });
        // JTextField 的 notify-field-accept 会拦截回车，空输入也不向根面板的默认按钮传递。
        input.addActionListener(event -> {
            if (composing) return;
            var updated = tags();
            if (updated.size() > committed.size()) {
                addTag(updated.getLast());
                refreshChips();
                SwingUtilities.invokeLater(() -> chips.scrollRectToVisible(new Rectangle(0, chips.getHeight() - 1, 1, 1)));
            }
            input.setText("");
        });
        entry.add(input);
        var left = new JPanel(new BorderLayout());
        left.setOpaque(false);
        left.add(entry, BorderLayout.NORTH);
        add(left, BorderLayout.WEST);
        var scroll = new JScrollPane(chips, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
            @Override public Dimension getPreferredSize() {
                return new Dimension(0, Math.min(chips.getPreferredSize().height, 2 * chips.rowHeight()));
            }
        };
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(28);
        add(scroll);
        chips.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) {
                ConnectionTagEditor.this.revalidate();
            }
        });
        initial.forEach(this::addTag);
    }

    List<String> tags() {
        var values = new ArrayList<>(committed);
        if (!composing) values.add(input.getText());
        return ConnectionTags.normalize(values);
    }

    private void addTag(String tag) {
        var chip = new JButton() {
            @Override public Dimension getPreferredSize() {
                var size = super.getPreferredSize();
                size.width = Math.min(size.width, Math.min(200, chips.availableWidth()));
                size.height = Math.max(28, size.height);
                return size;
            }
        };
        chip.putClientProperty("html.disable", true);
        chip.putClientProperty("jlshell.ideaForm", false);
        chip.putClientProperty("FlatLaf.style", "arc: 28; minimumWidth: 0; margin: 2,8,2,4; borderWidth: 0;"
                + "background: fade($Component.focusColor,16%); hoverBackground: fade($Component.focusColor,27%);"
                + "pressedBackground: fade($Component.focusColor,36%)");
        chip.setText(tag);
        chip.setIcon(new WorkbenchIcon(WorkbenchIcon.Kind.CLOSE));
        chip.setHorizontalTextPosition(SwingConstants.LEFT);
        chip.setToolTipText(i18n.get("connection.tags.remove", tag));
        chip.getAccessibleContext().setAccessibleName(chip.getToolTipText());
        chip.addActionListener(event -> {
            committed.remove(tag);
            chips.remove(chip);
            refreshChips();
            input.requestFocusInWindow();
        });
        committed.add(tag);
        chips.add(chip);
    }

    private void refreshChips() {
        // JScrollPane 是独立的验证根，行数变化还需要让上层表单重新分配高度。
        chips.revalidate();
        revalidate();
        chips.repaint();
    }

    private static final class Chips extends JPanel {
        private static final int GAP = 4;
        Chips() {
            super(new FlowLayout(FlowLayout.LEADING, GAP, 2));
            setOpaque(false);
            setName("connection-tag-chips");
        }
        int availableWidth() {
            return getWidth() > 0 ? Math.max(1, getWidth() - 2 * GAP) : 320;
        }
        int rowHeight() {
            return getComponentCount() == 0 ? 0 : getComponent(0).getPreferredSize().height + 2;
        }
        @Override public Dimension getPreferredSize() {
            int available = availableWidth(), x = 0, rows = 1;
            for (var item : getComponents()) {
                int w = item.getPreferredSize().width;
                if (x != 0 && x + GAP + w > available) {
                    rows++;
                    x = 0;
                }
                x += (x == 0 ? 0 : GAP) + w;
            }
            return new Dimension(0, rows * rowHeight() + 2);
        }
    }
}
