package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import javax.swing.*;
import java.awt.*;

/** Settings UI DSL style rows: related controls share a baseline; comments follow their controls. */
public final class SwingSettingsGeneralPage {
    private SwingSettingsGeneralPage() {}

    public record Values(String language, String theme, com.jlshell.ui.theme.AccentColor accent, String fontFamily,
                         int fontSize, int timeout, int keepAlive, boolean autoUpdate, String channel, String baseUrl,
                         SidebarLayout sidebarLayout) {
        public Values(String language, String theme, com.jlshell.ui.theme.AccentColor accent, String fontFamily,
                      int fontSize, int timeout, int keepAlive, boolean autoUpdate, String channel, String baseUrl) {
            this(language, theme, accent, fontFamily, fontSize, timeout, keepAlive, autoUpdate, channel, baseUrl,
                    SidebarLayout.COMPACT);
        }
    }

    public static JComponent create(Values initial, java.util.List<String> fontNames, I18nService i18n,
                                     com.jlshell.ui.service.MemoryReclaimService memory, java.util.function.Consumer<Values> changed) {
        JComboBox<String> language = new JComboBox<>(new String[]{"English", "中文 (简体)"});
        language.setName("settings-language");
        language.setSelectedIndex("zh_CN".equals(initial.language()) ? 1 : 0);
        var layout = new JComboBox<>(SidebarLayout.values()) {
            @Override public Dimension getPreferredSize() {
                var preferred = super.getPreferredSize();
                return new Dimension(Math.max(200, preferred.width), Math.max(30, getFontMetrics(getFont()).getHeight() + 12));
            }
        };
        layout.setName("settings-sidebar-layout");
        layout.setSelectedItem(initial.sidebarLayout());
        layout.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                     boolean selected, boolean focus) {
                String title = value instanceof SidebarLayout mode ? i18n.get(mode.labelKey()) : "";
                return super.getListCellRendererComponent(list, title, index, selected, focus);
            }
        });
        JLabel layoutLabel = label(i18n, SidebarLayout.LABEL);
        layoutLabel.setLabelFor(layout);
        JComboBox<String> theme = new JComboBox<>(new String[]{"Dark", "Light"}); theme.setName("settings-theme");
        theme.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                     boolean selected, boolean focus) {
                var title = i18n.get("Light".equals(value) ? "theme.light" : "theme.dark");
                return super.getListCellRendererComponent(list, title, index, selected, focus);
            }
        });
        theme.setSelectedIndex("LIGHT".equals(initial.theme()) ? 1 : 0);
        JComboBox<com.jlshell.ui.theme.AccentColor> accent = new JComboBox<>(com.jlshell.ui.theme.AccentColor.values());
        accent.setName("settings-accent"); accent.setSelectedItem(initial.accent());
        accent.setRenderer((list, value, index, selected, focus) -> {
            JLabel label = new JLabel(value == null ? "" : value.displayName());
            if (value != null) label.setIcon(new AccentSwatch(Color.decode(value.color())));
            label.setIconTextGap(7);
            label.setOpaque(true); label.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
            label.setBackground(selected ? list.getSelectionBackground() : list.getBackground());
            label.setForeground(selected ? list.getSelectionForeground() : list.getForeground()); return label;
        });
        String defaultFont = i18n.get("preferences.general.uiFont.default");
        var families = new java.util.ArrayList<>(fontNames); families.addFirst(defaultFont);
        JComboBox<String> font = new JComboBox<>(families.toArray(String[]::new)); font.setName("settings-ui-font");
        font.putClientProperty("jlshell.fontPicker", true); font.setMaximumRowCount(14);
        var monospaced = fontNames.stream().filter(name -> {
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            return lower.contains("mono") || lower.contains("code") || lower.contains("console") || lower.contains("courier") || lower.contains("typewriter");
        }).collect(java.util.stream.Collectors.toSet());
        font.setRenderer(new com.jlshell.ui.swing.idea.IdeaComboBoxRenderer(String::valueOf, true, true, monospaced,
                i18n.get("preferences.font.monospaced"), i18n.get("preferences.font.proportional")));
        font.setSelectedItem(initial.fontFamily() == null || initial.fontFamily().isBlank() ? defaultFont : initial.fontFamily());
        JSpinner size = new JSpinner(new SpinnerNumberModel(initial.fontSize(), 8, 24, 1)); size.setName("settings-size-8-24");
        GeneralSettingsPreview preview = new GeneralSettingsPreview();
        JTextField timeout = new JTextField(Integer.toString(initial.timeout())); timeout.setName("settings-connection-timeout");
        JTextField keepAlive = new JTextField(Integer.toString(initial.keepAlive())); keepAlive.setName("settings-connection-keepAlive");
        int[] lastValidTimeout = {initial.timeout()}, lastValidKeepAlive = {initial.keepAlive()};
        JCheckBox autoUpdate = new JCheckBox(i18n.get("preferences.updates.autoCheck"), initial.autoUpdate());
        JComboBox<String> channel = new JComboBox<>(new String[]{"stable", "beta"}); channel.setSelectedItem(initial.channel());
        JTextField url = new JTextField(initial.baseUrl());
        Runnable publish = () -> {
            String family = (String) font.getSelectedItem();
            if (defaultFont.equals(family)) family = null;
            try { int value = Integer.parseInt(timeout.getText().strip()); if (value > 0) lastValidTimeout[0] = value; }
            catch (NumberFormatException ignored) {}
            try { int value = Integer.parseInt(keepAlive.getText().strip()); if (value >= 0) lastValidKeepAlive[0] = value; }
            catch (NumberFormatException ignored) {}
            Values values = new Values(language.getSelectedIndex() == 1 ? "zh_CN" : "en", theme.getSelectedIndex() == 1 ? "LIGHT" : "DARK",
                    (com.jlshell.ui.theme.AccentColor) accent.getSelectedItem(), family, ((Number) size.getValue()).intValue(),
                    lastValidTimeout[0], lastValidKeepAlive[0], autoUpdate.isSelected(),
                    (String) channel.getSelectedItem(), url.getText().isBlank() ? com.jlshell.ui.service.update.UpdateService.DEFAULT_BASE_URL : url.getText().strip(),
                    (SidebarLayout) layout.getSelectedItem());
            preview.update(values);
            changed.accept(values);
        };
        for (JComboBox<?> combo : java.util.List.of(language, theme, accent, font, channel, layout)) combo.addActionListener(event -> publish.run());
        size.addChangeListener(event -> publish.run());
        autoUpdate.addActionListener(event -> publish.run());
        for (JTextField field : java.util.List.of(url, timeout, keepAlive)) field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent event) { publish.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent event) { publish.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent event) { publish.run(); }
        });
        JButton gc = new JButton(i18n.get("preferences.general.memoryGc")); gc.setEnabled(memory != null);
        JLabel memoryStatus = new JLabel();
        gc.addActionListener(event -> {
            gc.setEnabled(false); memoryStatus.setText(i18n.get("preferences.general.memoryGc.running"));
            memory.requestNowWithStatus(message -> { gc.setEnabled(true); memoryStatus.setText(i18n.get("preferences.general.memoryGc.done", message)); });
        });
        publish.run();
        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        SettingsStyle.page(form);
        form.setName("settings.generalForm");
        int row = 0;
        add(form, row++, SettingsStyle.row(
                group(label(i18n, "preferences.general.theme"), sized(theme, 200)),
                gap(12), group(new JLabel(i18n.get("preferences.general.accentColor")), sized(accent, 132))), 0);
        add(form, row++, SettingsStyle.row(label(i18n, "preferences.general.language"), sized(language, 200)), 6);
        add(form, row++, SettingsStyle.row(layoutLabel, layout), 6);

        add(form, row++, SettingsStyle.section(i18n.get("preferences.general.fontSection")), 20);
        add(form, row++, SettingsStyle.row(
                group(label(i18n, "preferences.general.uiFontFamily"), sized(font, 200)),
                gap(12), group(new JLabel(i18n.get("preferences.general.uiFontSize")), sized(size, 76))), 8);
        add(form, row++, SettingsStyle.section(i18n.get("preferences.general.uiFontPreview")), 16);
        add(form, row++, preview, 8);

        add(form, row++, SettingsStyle.section(i18n.get("preferences.connection.section")), 20);
        add(form, row++, SettingsStyle.row(label(i18n, "preferences.connection.timeout"), sized(timeout, 82),
                new JLabel(i18n.get("preferences.connection.timeoutUnit"))), 8);
        add(form, row++, SettingsStyle.row(label(i18n, "preferences.connection.keepAlive"), sized(keepAlive, 82),
                new JLabel(i18n.get("preferences.connection.keepAliveUnit"))), 6);
        add(form, row++, comment(i18n.get("preferences.connection.section.description")), 6);

        add(form, row++, SettingsStyle.section(i18n.get("preferences.general.systemSection")), 20);
        add(form, row++, SettingsStyle.row(gc, memoryStatus), 8);
        add(form, row++, comment(i18n.get("preferences.general.systemSection.description")), 6);

        add(form, row++, SettingsStyle.section(i18n.get("preferences.updates.title")), 20);
        add(form, row++, SettingsStyle.row(autoUpdate, gap(12),
                group(new JLabel(i18n.get("preferences.updates.channel")), sized(channel, 112))), 8);
        add(form, row++, SettingsStyle.row(label(i18n, "preferences.updates.baseUrl"), sized(url, 360)), 6);
        add(form, row, comment(i18n.get("preferences.updates.description")), 6);
        SettingsStyle.controls(form);
        var scroll = SettingsStyle.scroll(form);
        scroll.setName("settings.generalScroll");
        return scroll;
    }

    private record AccentSwatch(Color color) implements Icon {
        public int getIconWidth() { return 12; }
        public int getIconHeight() { return 12; }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            var g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(color);
                g.fillOval(x, y, 12, 12);
            } finally { g.dispose(); }
        }
    }

    private static void add(JPanel panel, int row, JComponent component, int top) {
        var c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 1;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(top, 0, 0, 0);
        panel.add(component, c);
    }

    private static JPanel group(Component... components) {
        FlowLayout layout = new FlowLayout(FlowLayout.LEFT, 6, 0);
        layout.setAlignOnBaseline(true);
        JPanel group = new JPanel(layout);
        group.setBorder(BorderFactory.createEmptyBorder(0, -6, 0, -6));
        group.setOpaque(false);
        for (Component component : components) group.add(component);
        return group;
    }

    private static JLabel label(I18nService i18n, String key) {
        var label = new JLabel(i18n.get(key));
        SettingsStyle.followMetrics(label, () -> {
            var size = label.getUI().getPreferredSize(label);
            label.setPreferredSize(new Dimension(Math.max(102, size.width), size.height));
        });
        return label;
    }

    private static Component gap(int width) { return Box.createHorizontalStrut(width); }

    private static JComponent sized(JComponent component, int width) {
        if (component instanceof JTextField text) text.setColumns(0);
        SettingsStyle.followMetrics(component, () -> {
            int extra = component instanceof JSpinner || component instanceof JComboBox<?>
                    ? Math.max(0, component.getFont().getSize() - 14) * (width <= 100 ? 5 : 8) : 0;
            int height = Math.max(30, component.getFontMetrics(component.getFont()).getHeight() + 12);
            component.setPreferredSize(new Dimension(width + extra, height));
        });
        return component;
    }

    private static JComponent comment(String text) {
        var comment = new JTextArea(text);
        comment.setLineWrap(true);
        comment.setWrapStyleWord(true);
        comment.setEditable(false);
        comment.setFocusable(false);
        comment.setOpaque(false);
        comment.setBorder(null);
        comment.setFont(UIManager.getFont("defaultFont").deriveFont(Font.PLAIN));
        comment.setRows(1);
        return comment;
    }
}
