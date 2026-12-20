package com.jlshell.preview;

import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.host.HostExtensions.FileRef;
import com.jlshell.plugin.api.lifecycle.Registration;
import java.awt.*;
import java.nio.charset.Charset;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import javax.swing.event.*;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rtextarea.RTextScrollPane;
import static com.jlshell.preview.PreviewBar.*;

final class TextEditor extends JPanel implements AutoCloseable {
    private final FileRef file;
    private final FileStore store;
    private final Executor executor;
    private final RSyntaxTextArea editor;
    private final JLabel status = muted("");
    private final JLabel position = muted("");
    private final JLabel format = muted("");
    private final Box actions = Box.createHorizontalBox();
    private final JTextField query = new JTextField();
    private final JPanel search = strip(true);
    private final JLabel result = muted("");
    private final javax.swing.Timer debounce = new javax.swing.Timer(120, event -> refreshSearch());
    private int matches;
    private final JButton save = new JButton("保存…");
    private final JButton compare = new JButton("对比修改");
    private final JButton reload = tool(Glyph.RELOAD, "重新加载");
    private final JComboBox<String> encoding = new JComboBox<>(new String[]{"UTF-8", "GB18030", "UTF-16LE", "UTF-16BE", "ISO-8859-1"});
    private final List<Registration> subscriptions = new ArrayList<>();
    private FileStore.Loaded original;
    private TextContent content;
    private boolean busy;
    private boolean loading;
    private volatile boolean closed;

    TextEditor(FileRef file, FileStore store, FileStore.Loaded original, TextContent content,
               ProgramPluginContext context, Executor executor) {
        super(new BorderLayout());
        this.file = file; this.store = store; this.executor = executor;
        editor = CodeEditors.create(file.name(), true);
        save.putClientProperty("jlshell.primary", true);
        save.putClientProperty("jlshell.settingsControl", true);
        compare.putClientProperty("jlshell.settingsControl", true);
        var find = tool(Glyph.SEARCH, "查找 (⌘ / Ctrl + F)");
        var wrap = tool(Glyph.WRAP, "自动换行");
        wrap.setModel(new JToggleButton.ToggleButtonModel());
        wrap.addActionListener(e -> editor.setLineWrap(wrap.isSelected()));
        find.addActionListener(e -> openSearch());
        actions.add(find);
        actions.add(wrap);
        actions.add(reload);
        actions.add(Box.createHorizontalStrut(10));
        actions.add(compare);
        actions.add(Box.createHorizontalStrut(8));
        actions.add(save);
        installSearch();
        add(search, BorderLayout.NORTH);
        add(CodeEditors.scroll(editor));
        var footer = strip(false);
        footer.add(status);
        var details = Box.createHorizontalBox();
        details.add(position);
        details.add(Box.createHorizontalStrut(18));
        details.add(format);
        details.add(Box.createHorizontalStrut(12));
        encoding.getAccessibleContext().setAccessibleName("文件编码");
        encoding.setToolTipText("使用所选编码重新加载");
        encoding.putClientProperty("jlshell.ideaForm", false);
        encoding.putClientProperty("JComponent.sizeVariant", "small");
        details.add(encoding);
        footer.add(details, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
        editor.addCaretListener(e -> updatePosition());
        apply(original, content);
        editor.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { changed(); }
            public void removeUpdate(DocumentEvent event) { changed(); }
            public void changedUpdate(DocumentEvent event) { changed(); }
        });
        save.addActionListener(event -> review(true));
        compare.addActionListener(event -> review(false));
        reload.addActionListener(event -> reload(null));
        encoding.addActionListener(event -> {
            if (!loading) reload(Charset.forName((String) encoding.getSelectedItem()));
        });
        editor.getInputMap().put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_S,
                (GraphicsEnvironment.isHeadless() ? java.awt.event.InputEvent.CTRL_DOWN_MASK : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx())), "preview-save");
        editor.getActionMap().put("preview-save", new AbstractAction() {
            public void actionPerformed(java.awt.event.ActionEvent event) { if (save.isEnabled()) review(true); }
        });
        if (context.fonts().available()) subscriptions.add(context.fonts().onTerminalFontChanged(font ->
                SwingUtilities.invokeLater(() -> { if (!closed) CodeEditors.font(editor, font); })));
        subscriptions.add(context.themeNameProperty().subscribe(theme -> SwingUtilities.invokeLater(() -> {
            if (!closed) CodeEditors.theme(editor);
        })));
    }
    Box actions() { return actions; }

    private void updatePosition() {
        if (closed) return;
        int offset = editor.getCaretPosition();
        var root = editor.getDocument().getDefaultRootElement();
        int line = root.getElementIndex(offset);
        int column = offset - root.getElement(line).getStartOffset();
        int selected = editor.getSelectionEnd() - editor.getSelectionStart();
        position.setText((selected > 0 ? "已选 " + selected + "    " : "")
                + "行 " + (line + 1) + "   列 " + (column + 1));
    }

    private void installSearch() {
        search.setVisible(false);
        query.putClientProperty("JTextField.placeholderText", "在文件中查找");
        query.putClientProperty("JTextField.leadingIcon", Glyph.SEARCH);
        query.putClientProperty("JTextField.showClearButton", true);
        query.getAccessibleContext().setAccessibleName("在文件中查找");
        debounce.setRepeats(false);
        query.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { scheduleSearch(); }
            public void removeUpdate(DocumentEvent event) { scheduleSearch(); }
            public void changedUpdate(DocumentEvent event) { scheduleSearch(); }
        });
        query.addActionListener(e -> find(true));
        var previous = tool(Glyph.UP, "上一个 (Shift + Enter)");
        var next = tool(Glyph.DOWN, "下一个 (Enter)");
        var close = tool(Glyph.CLOSE, "关闭查找 (Esc)");
        previous.addActionListener(e -> find(false));
        next.addActionListener(e -> find(true));
        close.addActionListener(e -> closeSearch());
        var tools = Box.createHorizontalBox();
        tools.add(result);
        tools.add(Box.createHorizontalStrut(6));
        tools.add(previous);
        tools.add(next);
        tools.add(close);
        search.add(query);
        search.add(tools, BorderLayout.EAST);
        int menu = GraphicsEnvironment.isHeadless() ? java.awt.event.InputEvent.CTRL_DOWN_MASK
                : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        editor.registerKeyboardAction(e -> openSearch(), KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F, menu),
                WHEN_FOCUSED);
        query.registerKeyboardAction(e -> find(false), KeyStroke.getKeyStroke("shift ENTER"), WHEN_FOCUSED);
    }

    private void openSearch() {
        String selected = editor.getSelectedText();
        if (selected != null && selected.length() <= 256 && !selected.contains("\n")) query.setText(selected);
        search.setVisible(true);
        refreshSearch();
        registerKeyboardAction(e -> closeSearch(), KeyStroke.getKeyStroke("ESCAPE"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        registerKeyboardAction(e -> find(true), KeyStroke.getKeyStroke("F3"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        registerKeyboardAction(e -> find(false), KeyStroke.getKeyStroke("shift F3"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        query.requestFocusInWindow();
        query.selectAll();
    }

    private void closeSearch() {
        unregisterKeyboardAction(KeyStroke.getKeyStroke("ESCAPE"));
        unregisterKeyboardAction(KeyStroke.getKeyStroke("F3"));
        unregisterKeyboardAction(KeyStroke.getKeyStroke("shift F3"));
        search.setVisible(false);
        debounce.stop();
        SearchHighlights.mark(editor, "");
        editor.requestFocusInWindow();
    }

    private void scheduleSearch() {
        if (closed || !search.isVisible()) return;
        debounce.stop();
        matches = SearchHighlights.mark(editor, "");
        result.setText("");
        if (!query.getText().isEmpty()) debounce.restart();
    }

    private void refreshSearch() {
        debounce.stop();
        if (closed || !search.isVisible()) return;
        String term = query.getText();
        matches = SearchHighlights.mark(editor, term);
        result.setText(term.isEmpty() ? "" : matches == 0 ? "未找到" : matches + " 处");
    }

    private void find(boolean forward) {
        if (debounce.isRunning()) refreshSearch();
        if (matches > 0) result.setText(SearchHighlights.select(editor, forward) + " / " + matches);
    }

    boolean dirty() { return !content.text().equals(editor.getText()); }
    boolean busy() { return busy; }
    private void changed() {
        if (closed || loading) return;
        scheduleSearch();
        boolean modified = dirty();
        save.setEnabled(!busy && modified);
        compare.setEnabled(!busy && modified);
        if (!busy) {
            status.setText((modified ? "● 未保存    " : "") + editor.getLineCount() + " 行    "
                    + editor.getDocument().getLength() + " 字符");
            status.setToolTipText(null);
        }
    }
    private String newlineName() { return content.newline().equals("\r\n") ? "CRLF" : content.newline().equals("\r") ? "CR" : "LF"; }
    private void apply(FileStore.Loaded loaded, TextContent decoded) {
        original = loaded; content = decoded; loading = true;
        try {
            encoding.setSelectedItem(decoded.charset().name());
            editor.setText(decoded.text()); editor.setCaretPosition(0); editor.discardAllEdits();
        } finally { loading = false; }
        String language = editor.getSyntaxEditingStyle().replace("text/", "");
        format.setText(switch (language) {
            case "unix" -> "Shell";
            case "plain" -> "纯文本";
            case "log" -> "日志";
            case "config" -> "配置";
            case "vim" -> "Vim";
            default -> language.toUpperCase(Locale.ROOT);
        } + "    " + newlineName());
        updatePosition();
        changed();
    }
    private void setBusy(boolean value, String message) {
        busy = value; editor.setEditable(!value); encoding.setEnabled(!value); reload.setEnabled(!value);
        changed(); if (message != null) status.setText(message);
    }
    private void reload(Charset charset) {
        if (busy || closed) return;
        if (dirty() && PreviewDialog.show(this, "重新加载会放弃当前修改，是否继续？", "重新加载",
                JOptionPane.QUESTION_MESSAGE, "重新加载", "继续编辑") != 0) {
            loading = true; encoding.setSelectedItem(content.charset().name()); loading = false; return;
        }
        setBusy(true, "正在加载…");
        CompletableFuture.supplyAsync(() -> {
            try {
                var loaded = store.read(file, FileStore.TEXT_LIMIT);
                return Map.entry(loaded, TextContent.decode(loaded.bytes(), charset));
            } catch (Exception error) { throw new CompletionException(error); }
        }, executor).whenComplete((loaded, error) -> SwingUtilities.invokeLater(() -> {
            if (closed) return;
            setBusy(false, null);
            if (error != null) {
                loading = true; encoding.setSelectedItem(content.charset().name()); loading = false;
                failure(error);
            } else apply(loaded.getKey(), loaded.getValue());
        }));
    }
    private void review(boolean saving) {
        if (busy || closed || !dirty()) return;
        String edited = editor.getText();
        setBusy(true, "正在计算差异…");
        TextContent format = content;
        CompletableFuture.supplyAsync(() -> {
            try { format.encode(edited); }
            catch (Exception invalid) { throw new CompletionException(invalid); }
            return TextDiff.compare(format.text(), edited);
        }, executor)
                .whenComplete((changes, error) -> SwingUtilities.invokeLater(() -> {
                    if (closed) return;
                    if (error != null) { setBusy(false, null); failure(error); return; }
                    boolean confirmed = showDiff(edited, changes, saving);
                    if (confirmed && saving) write(edited);
                    else setBusy(false, null);
                }));
    }
    private boolean showDiff(String edited, List<TextDiff.Change> changes, boolean saving) {
        var before = CodeEditors.create(file.name(), false);
        var after = CodeEditors.create(file.name(), false);
        before.setFont(editor.getFont()); after.setFont(editor.getFont());
        before.setText(content.text()); after.setText(edited);
        before.setCaretPosition(0); after.setCaretPosition(0);
        for (var change : changes) {
            highlight(before, change.oldStart(), change.oldCount(), new Color(215, 75, 75, 65));
            highlight(after, change.newStart(), change.newCount(), new Color(50, 180, 110, 65));
        }
        var left = CodeEditors.scroll(before);
        var right = CodeEditors.scroll(after);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, titled("原始内容   −" + changes.stream().mapToInt(TextDiff.Change::oldCount).sum(), left),
                titled("修改后   +" + changes.stream().mapToInt(TextDiff.Change::newCount).sum(), right));
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setResizeWeight(0.5); split.setDividerLocation(0.5);
        final boolean[] adjusting = {false};
        left.getVerticalScrollBar().addAdjustmentListener(event -> syncScroll(left, right, adjusting));
        right.getVerticalScrollBar().addAdjustmentListener(event -> syncScroll(right, left, adjusting));
        var body = new JPanel(new BorderLayout(0, 10));
        body.add(new JLabel(changes.size() + " 处差异 · " + content.charset().displayName()
                + " · " + newlineName() + " · 保存时检查文件版本并创建备份"), BorderLayout.NORTH);
        body.add(split);
        var screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        body.setPreferredSize(new Dimension(Math.min(1100, Math.max(480, screen.width - 120)),
                Math.min(650, Math.max(300, screen.height - 160))));
        String[] options = saving ? new String[]{"确认保存", "继续编辑"} : new String[]{"返回编辑"};
        int choice = PreviewDialog.show(this, body, "修改对比 · " + file.name(), JOptionPane.PLAIN_MESSAGE, options);
        return saving && choice == 0;
    }
    private static JPanel titled(String title, JComponent body) {
        var panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel(title), BorderLayout.NORTH); panel.add(body); return panel;
    }
    private static void syncScroll(RTextScrollPane from, RTextScrollPane to, boolean[] adjusting) {
        if (adjusting[0]) return;
        adjusting[0] = true;
        try {
            var source = from.getVerticalScrollBar(); var target = to.getVerticalScrollBar();
            int range = source.getMaximum() - source.getVisibleAmount();
            target.setValue(range <= 0 ? 0 : (int) ((long) source.getValue() * (target.getMaximum() - target.getVisibleAmount()) / range));
        } finally { adjusting[0] = false; }
    }
    private static void highlight(RSyntaxTextArea area, int start, int count, Color color) {
        try {
            for (int line = start; line < start + count; line++) area.addLineHighlight(line, color);
        } catch (javax.swing.text.BadLocationException error) { throw new IllegalArgumentException(error); }
    }
    private void write(String edited) {
        setBusy(true, "正在保存…");
        TextContent format = content;
        FileStore.Loaded previous = original;
        CompletableFuture.supplyAsync(() -> {
            try {
                byte[] bytes = format.encode(edited);
                String backup = store.write(file, previous, bytes);
                return Map.entry(new FileStore.Loaded(bytes, FileStore.hash(bytes), previous.localTarget()), Objects.toString(backup, ""));
            } catch (Exception error) { throw new CompletionException(error); }
        }, executor).whenComplete((result, error) -> SwingUtilities.invokeLater(() -> {
            if (closed) return;
            setBusy(false, null);
            if (error != null) failure(error);
            else {
                try { apply(result.getKey(), TextContent.decode(result.getKey().bytes(), content.charset())); }
                catch (Exception impossible) { failure(impossible); }
                status.setText("已保存 · 备份 " + result.getValue()); status.setToolTipText(result.getValue());
            }
        }));
    }
    private void failure(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException) && error.getCause() != null) error = error.getCause();
        status.setText("操作失败 · " + error.getMessage());
        JTextArea message = new JTextArea(Objects.toString(error.getMessage(), error.getClass().getSimpleName()));
        message.setEditable(false);
        message.setOpaque(false);
        message.setLineWrap(true);
        message.setWrapStyleWord(true);
        message.setColumns(34);
        PreviewDialog.show(this, message, "文件操作失败", JOptionPane.ERROR_MESSAGE, "确定");
    }
    @Override public void close() {
        if (closed) return;
        closed = true;
        debounce.stop();
        SearchHighlights.mark(editor, "");
        subscriptions.forEach(Registration::close); subscriptions.clear();
        query.setText("");
        editor.clearParsers(); editor.setCodeFoldingEnabled(false); editor.setMarkOccurrences(false);
        editor.setText(""); editor.discardAllEdits();
        original = null; content = null;
    }
}
