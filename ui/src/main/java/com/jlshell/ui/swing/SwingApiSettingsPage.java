package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** API preferences and searchable RPC documentation, without a scene graph. */
public final class SwingApiSettingsPage extends JPanel {
    public record Entry(String name, String type, String description, String detail, String method,
                        String endpoint, String request, String schema) {}

    public SwingApiSettingsPage(boolean enabled, String savedPort, String status, Supplier<String> token, List<Entry> entries,
                                 I18nService i18n, BiConsumer<Boolean, String> changed) {
        super(new BorderLayout(0, 20));
        setName("settings.apiForm");
        SettingsStyle.page(this);
        JCheckBox active = new JCheckBox(i18n.get("api.enabled"), enabled);
        JTextField port = new JTextField(savedPort, 6);
        port.setEnabled(enabled);
        active.addActionListener(event -> { port.setEnabled(active.isSelected()); changed.accept(active.isSelected(), port.getText()); });
        watch(port, () -> changed.accept(active.isSelected(), port.getText()));
        JButton copyToken = new JButton(i18n.get("api.copyToken"));
        String currentToken = token.get();
        copyToken.setEnabled(currentToken != null && !currentToken.isBlank());
        copyToken.addActionListener(event -> copy(copyToken, token.get(), i18n));
        JPanel configuration = new JPanel(new BorderLayout(0, 10));
        configuration.setOpaque(false);
        configuration.add(SettingsStyle.section(i18n.get("api.config.title")), BorderLayout.NORTH);
        configuration.add(SettingsStyle.row(active, new JLabel(i18n.get("api.port")), port, new JLabel(status), copyToken));
        configuration.add(SettingsStyle.secondary(new JLabel(i18n.get("api.tokenHint") + "  ·  " + i18n.get("api.restartRequired"))), BorderLayout.SOUTH);
        add(configuration, BorderLayout.NORTH);

        DefaultListModel<Entry> model = new DefaultListModel<>();
        JList<Entry> list = new JList<>(model);
        list.setName("settings-api-methods");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(Math.max(52, 2 * list.getFontMetrics(list.getFont()).getHeight() + 16));
        list.setFixedCellWidth(1); // Keep long plugin method names within the resizable column.
        list.setCellRenderer((items, entry, index, selected, focus) -> {
            var cell = new JPanel(new BorderLayout(10, 0));
            var kind = entry.type().equals(i18n.get("api.docs.system")) ? WorkbenchIcon.Kind.SERVER : WorkbenchIcon.Kind.PLUGIN;
            cell.add(new JLabel(new WorkbenchIcon(kind)), BorderLayout.WEST);
            var lines = new JPanel(new GridLayout(2, 1, 0, 2));
            lines.setOpaque(false);
            var name = new JLabel();
            name.putClientProperty("html.disable", true);
            name.setText(entry.name());
            name.setFont(name.getFont().deriveFont(Font.BOLD));
            lines.add(name);
            lines.add(SettingsStyle.secondary(new JLabel(entry.type())));
            cell.add(lines);
            return SettingsStyle.choice(cell, selected);
        });
        CodePane text = new CodePane();
        text.setName("settings-api-documentation");
        JPanel detail = new JPanel(new BorderLayout(0, 8));
        detail.setOpaque(false);
        JButton copyAll = new JButton(i18n.get("api.docs.copy"));
        copyAll.addActionListener(event -> copy(copyAll, text.getText(), i18n));
        JButton sections = new JButton(i18n.get("api.docs.copySection"), new WorkbenchIcon(WorkbenchIcon.Kind.CHEVRON_DOWN));
        sections.setHorizontalTextPosition(SwingConstants.LEFT);
        var menu = new JPopupMenu();
        sections.addActionListener(e -> menu.show(sections, 0, sections.getHeight()));
        JPanel copies = new JPanel(new BorderLayout(8, 0));
        copies.setOpaque(false);
        var title = new JLabel();
        title.putClientProperty("html.disable", true);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 1));
        copies.add(title);
        JPanel copyActions = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        copyActions.setOpaque(false);
        copyActions.add(copyAll);
        copyActions.add(sections);
        copies.add(copyActions, BorderLayout.EAST);
        String[] keys = {"api.docs.copyMethod", "api.docs.copyEndpoint", "api.docs.copyRequest", "api.docs.copySchema"};
        for (int index = 0; index < keys.length; index++) {
            int section = index;
            JMenuItem button = new JMenuItem(i18n.get(keys[index]));
            button.addActionListener(event -> {
                Entry selected = list.getSelectedValue();
                if (selected == null) return;
                String value = switch (section) { case 0 -> selected.method(); case 1 -> selected.endpoint(); case 2 -> selected.request(); default -> selected.schema(); };
                copy(sections, value, i18n);
            });
            menu.add(button);
        }
        detail.add(copies, BorderLayout.NORTH);
        detail.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 2));
        detail.add(SettingsStyle.insetScroll(text));
        list.addListSelectionListener(event -> {
            if (event.getValueIsAdjusting()) return;
            Entry selected = list.getSelectedValue();
            title.setText(selected == null ? "JSON-RPC" : selected.name());
            text.showCode(selected == null ? "" : selected.detail());
            copyAll.setEnabled(selected != null);
            sections.setEnabled(selected != null);
        });
        var methods = SettingsStyle.surface(SettingsStyle.insetScroll(list));
        var documentation = SettingsStyle.surface(detail);
        methods.setMinimumSize(new Dimension(140, 80));
        documentation.setMinimumSize(new Dimension(270, 80));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, methods, documentation);
        split.setOpaque(false);
        split.setDividerSize(12);
        split.setResizeWeight(.3); split.setDividerLocation(230); split.setBorder(BorderFactory.createEmptyBorder());
        JTextField search = new JTextField();
        WorkbenchControls.search(search, i18n.get("api.docs.search"));
        search.setName("settings-api-search");
        Runnable filter = () -> {
            String query = search.getText().strip().toLowerCase(Locale.ROOT);
            model.clear();
            model.addAll(entries.stream().filter(entry -> (entry.name() + " " + entry.type() + " " + entry.description()).toLowerCase(Locale.ROOT).contains(query)).toList());
            if (!model.isEmpty()) list.setSelectedIndex(0);
        };
        watch(search, filter);
        JPanel browser = new JPanel(new BorderLayout(0, 12)); browser.setOpaque(false);
        browser.add(search, BorderLayout.NORTH); browser.add(split);
        browser.add(SettingsStyle.secondary(new JLabel(i18n.get("api.docs.hint"))), BorderLayout.SOUTH);
        add(browser);
        SettingsStyle.controls(configuration); SettingsStyle.controls(browser);
        copyAll.setEnabled(false);
        sections.setEnabled(false);
        filter.run();
    }

    private static void watch(JTextField field, Runnable action) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { action.run(); }
            public void removeUpdate(DocumentEvent event) { action.run(); }
            public void changedUpdate(DocumentEvent event) { action.run(); }
        });
    }
    private static void copy(JButton button, String value, I18nService i18n) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(value == null ? "" : value), null);
        if (Boolean.TRUE.equals(button.getClientProperty("copy.feedback"))) return;
        String previous = button.getText(); button.setText(i18n.get("api.copy.copied")); button.putClientProperty("copy.feedback", true);
        Timer reset = new Timer(1400, event -> { button.setText(previous); button.putClientProperty("copy.feedback", false); });
        reset.setRepeats(false); reset.start();
    }

    private static final class CodePane extends JTextPane {
        private static final Pattern TOKENS = Pattern.compile("(https?://[^\\s]+)|(\"(?:\\\\.|[^\"\\\\])*\")|\\b(true|false|null)\\b|(?<![\\w.])(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)\\b|([{}\\[\\],:])");
        private static final Pattern HEADING = Pattern.compile("(?m)^([\\p{L}][^\\n:]{0,42}):");
        private String code;
        CodePane() { setEditable(false); setMargin(new Insets(4, 0, 6, 10)); }
        void showCode(String value) { code = value; setText(value); highlight(); setCaretPosition(0); }
        @Override public void updateUI() { super.updateUI(); if (code != null) highlight(); }
        private void highlight() {
            var document = getStyledDocument();
            SimpleAttributeSet normal = new SimpleAttributeSet();
            StyleConstants.setForeground(normal, UIManager.getColor("TextPane.foreground"));
            StyleConstants.setFontFamily(normal, Font.MONOSPACED);
            StyleConstants.setFontSize(normal, UIManager.getFont("Label.font").getSize());
            StyleConstants.setLineSpacing(normal, .16f);
            document.setParagraphAttributes(0, document.getLength(), normal, true);
            document.setCharacterAttributes(0, document.getLength(), normal, true);
            var matcher = TOKENS.matcher(code);
            while (matcher.find()) {
                boolean key = matcher.group(2) != null && matcher.end() < code.length() && code.charAt(matcher.end()) == ':';
                Color color = key || matcher.group(1) != null || matcher.group(3) != null || matcher.group(4) != null
                        ? SwingTheme.color("formLink") : matcher.group(5) != null ? SwingTheme.color("secondary")
                        : UIManager.getColor("TextPane.foreground");
                var token = new SimpleAttributeSet();
                StyleConstants.setForeground(token, color);
                document.setCharacterAttributes(matcher.start(), matcher.end() - matcher.start(), token, false);
            }
            var heading = new SimpleAttributeSet();
            StyleConstants.setFontFamily(heading, UIManager.getFont("Label.font").getFamily());
            StyleConstants.setBold(heading, true);
            StyleConstants.setForeground(heading, SwingTheme.color("formLink"));
            var labels = HEADING.matcher(code);
            while (labels.find()) {
                if (!code.startsWith("//", labels.end()))
                    document.setCharacterAttributes(labels.start(), labels.end() - labels.start(), heading, false);
            }
        }
    }
}
