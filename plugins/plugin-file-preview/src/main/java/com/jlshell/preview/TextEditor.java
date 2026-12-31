package com.jlshell.preview;

import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.host.HostExtensions.FileRef;
import com.jlshell.plugin.api.lifecycle.Registration;
import java.awt.*;
import java.awt.event.*;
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
    private final JButton position = new JButton();
    private final JTextField jump = new JTextField(9);
    private final JLabel format = muted("");
    private final Box actions = Box.createHorizontalBox();
    private final JTextField query = new JTextField();
    private final JTextField replacement = new JTextField();
    private final JPanel replaceBar = new JPanel(new BorderLayout(6, 0));
    private final JButton replace = new JButton("替换");
    private final JButton replaceAll = new JButton("全部替换");
    private final JPanel search = strip(true);
    private final JLabel result = muted("");
    private final javax.swing.Timer debounce = new javax.swing.Timer(120, event -> refreshSearch());
    private int matches;
    private final JButton save = new JButton("保存…");
    private final JButton compare = new JButton("对比修改");
    private final JButton reload = tool(Glyph.RELOAD, "重新加载");
    private final JComboBox<String> encoding = TextEncoding.selector();
    private Charset selectedEncoding;
    private final List<Registration> subscriptions = new ArrayList<>();
    private FileStore.Loaded original;
    private TextContent content;
    private boolean busy;
    private boolean loading;
    private volatile boolean closed;

    TextEditor(FileRef file, FileStore store, FileStore.Loaded original, TextContent content,
               ProgramPluginContext context, Executor executor) {
        this(file, store, original, content, context, executor, null);
    }

    TextEditor(FileRef file, FileStore store, FileStore.Loaded original, TextContent content,
               ProgramPluginContext context, Executor executor, Charset selectedEncoding) {
        super(new BorderLayout());
        this.file = file; this.store = store; this.executor = executor;
        this.selectedEncoding = selectedEncoding;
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
        installJump();
        details.add(position);
        details.add(jump);
        details.add(Box.createHorizontalStrut(18));
        details.add(format);
        details.add(Box.createHorizontalStrut(12));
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
        reload.addActionListener(event -> reload(selectedEncoding, true));
        encoding.addActionListener(event -> {
            if (!loading) reload(TextEncoding.selection(encoding), false);
        });
        editor.registerKeyboardAction(e -> { if (save.isEnabled()) review(true); },
                KeyStroke.getKeyStroke(KeyEvent.VK_S, CodeEditors.shortcut()), WHEN_FOCUSED);
        if (context.fonts().available()) subscriptions.add(context.fonts().onTerminalFontChanged(font ->
                SwingUtilities.invokeLater(() -> { if (!closed) CodeEditors.font(editor, font); })));
        subscriptions.add(context.themeNameProperty().subscribe(theme -> SwingUtilities.invokeLater(() -> {
            if (!closed) CodeEditors.theme(editor);
        })));
    }
    Box actions() { return actions; }
    Charset selectedEncoding() { return selectedEncoding; }

    private void installJump() {
        position.setName("preview.position");
        position.putClientProperty("JButton.buttonType", "toolBarButton");
        position.setToolTipText("跳转到行或行:列 (⌘ / Ctrl + G)");
        position.addActionListener(e -> openJump());
        jump.setName("preview.jump");
        jump.getAccessibleContext().setAccessibleName("跳转到行或行:列");
        jump.setToolTipText("输入行号或行:列，按 Enter 跳转，Esc 取消");
        jump.setVisible(false);
        jump.addActionListener(e -> {
            if (jumpTo(jump.getText())) {
                closeJump();
                editor.requestFocusInWindow();
            } else {
                jump.putClientProperty("JComponent.outline", "error");
                jump.selectAll();
            }
        });
        jump.addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent event) { if (!event.isTemporary()) closeJump(); }
        });
        jump.registerKeyboardAction(e -> { closeJump(); editor.requestFocusInWindow(); },
                KeyStroke.getKeyStroke("ESCAPE"), WHEN_FOCUSED);
        editor.registerKeyboardAction(e -> openJump(), KeyStroke.getKeyStroke(KeyEvent.VK_G, CodeEditors.shortcut()),
                WHEN_FOCUSED);
    }

    private void openJump() {
        jump.putClientProperty("JComponent.outline", null);
        jump.setText(Integer.toString(editor.getCaretLineNumber() + 1));
        position.setVisible(false);
        jump.setVisible(true);
        jump.requestFocusInWindow();
        jump.selectAll();
    }

    private void closeJump() {
        jump.setVisible(false);
        position.setVisible(true);
    }

    private boolean jumpTo(String input) {
        var parts = input.strip().split("[:：]", 2);
        try {
            int line = Integer.parseInt(parts[0]) - 1;
            int column = parts.length == 1 ? 0 : Integer.parseInt(parts[1]) - 1;
            if (line < 0 || line >= editor.getLineCount() || column < 0) return false;
            int start = editor.getLineStartOffset(line);
            int end = editor.getLineEndOffset(line) - (line + 1 == editor.getLineCount() ? 0 : 1);
            if (column > end - start) return false;
            if (editor.isCodeFoldingEnabled()) editor.getFoldManager().ensureOffsetNotInClosedFold(start);
            editor.setCaretPosition(start + column);
            return true;
        } catch (NumberFormatException | javax.swing.text.BadLocationException invalid) { return false; }
    }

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
        var toggle = new JButton("替换");
        toggle.setName("preview.replace.toggle");
        toggle.setToolTipText("展开或收起替换 (Ctrl + H / ⌥⌘F)");
        toggle.putClientProperty("JButton.buttonType", "toolBarButton");
        toggle.addActionListener(e -> setReplaceVisible(!replaceBar.isVisible()));
        tools.add(toggle);
        tools.add(close);
        search.add(query);
        search.add(tools, BorderLayout.EAST);
        replaceBar.setOpaque(false);
        replaceBar.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        replacement.setName("preview.replacement");
        replacement.putClientProperty("JTextField.placeholderText", "替换为（留空删除）");
        replacement.getAccessibleContext().setAccessibleName("替换为");
        replacement.addActionListener(e -> replace(false));
        replace.setName("preview.replace");
        replaceAll.setName("preview.replaceAll");
        replace.addActionListener(e -> replace(false));
        replaceAll.addActionListener(e -> replace(true));
        var buttons = Box.createHorizontalBox();
        buttons.add(replace);
        buttons.add(Box.createHorizontalStrut(6));
        buttons.add(replaceAll);
        replaceBar.add(replacement);
        replaceBar.add(buttons, BorderLayout.EAST);
        replaceBar.setVisible(false);
        search.add(replaceBar, BorderLayout.SOUTH);
        int menu = CodeEditors.shortcut();
        editor.registerKeyboardAction(e -> openSearch(), KeyStroke.getKeyStroke(KeyEvent.VK_F, menu), WHEN_FOCUSED);
        var replaceKey = menu == InputEvent.META_DOWN_MASK
                ? KeyStroke.getKeyStroke(KeyEvent.VK_F, menu | InputEvent.ALT_DOWN_MASK)
                : KeyStroke.getKeyStroke(KeyEvent.VK_H, menu);
        editor.registerKeyboardAction(e -> { openSearch(); setReplaceVisible(true); }, replaceKey, WHEN_FOCUSED);
        query.registerKeyboardAction(e -> find(false), KeyStroke.getKeyStroke("shift ENTER"), WHEN_FOCUSED);
    }

    private void setReplaceVisible(boolean visible) {
        replaceBar.setVisible(visible);
        if (visible && !query.getText().isEmpty()) {
            replacement.requestFocusInWindow();
            replacement.selectAll();
        } else query.requestFocusInWindow();
    }

    private void replace(boolean all) {
        if (busy || closed || query.getText().isEmpty()) return;
        refreshSearch();
        if (matches == 0) return;
        String term = query.getText();
        String value = replacement.getText();
        if (!all && !term.equalsIgnoreCase(editor.getSelectedText())) find(true);
        long length = editor.getDocument().getLength() + (long) (all ? matches : 1) * (value.length() - term.length());
        if (length > FileStore.TEXT_LIMIT) {
            result.setText("替换后超过编辑上限");
            return;
        }
        int count = all ? matches : 1;
        editor.beginAtomicEdit();
        try {
            if (all) {
                String text = editor.getText();
                var output = new StringBuilder((int) length);
                int[] cursor = {0};
                new LiteralSearch(term).forEachMatch(text, index -> {
                    output.append(text, cursor[0], index).append(value);
                    cursor[0] = index + term.length();
                });
                editor.selectAll();
                editor.replaceSelection(output.append(text, cursor[0], text.length()).toString());
            } else editor.replaceSelection(value);
        } finally { editor.endAtomicEdit(); }
        refreshSearch();
        if (all || matches == 0) result.setText("已替换 " + count + " 处");
        else find(true);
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
        replaceBar.setVisible(false);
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
            encoding.setToolTipText((selectedEncoding == null ? "自动识别" : "手动选择") + " · "
                    + decoded.charset().name() + (decoded.bom().length == 0 ? "" : " · BOM")
                    + "。切换编码会重新解读原始内容");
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
        replace.setEnabled(!value); replaceAll.setEnabled(!value);
        changed(); if (message != null) status.setText(message);
    }
    private void reload(Charset charset, boolean fromDisk) {
        if (busy || closed) return;
        if (dirty() && PreviewDialog.show(this, "重新加载会放弃当前修改，是否继续？", "重新加载",
                JOptionPane.QUESTION_MESSAGE, "重新加载", "继续编辑") != 0) {
            loading = true; encoding.setSelectedItem(content.charset().name()); loading = false; return;
        }
        setBusy(true, "正在加载…");
        var snapshot = original;
        int caret = editor.getCaretPosition();
        CompletableFuture.supplyAsync(() -> {
            try {
                var loaded = fromDisk ? store.read(file, FileStore.TEXT_LIMIT) : snapshot;
                return Map.entry(loaded, TextContent.decode(loaded.bytes(), charset));
            } catch (Exception error) { throw new CompletionException(error); }
        }, executor).whenComplete((loaded, error) -> SwingUtilities.invokeLater(() -> {
            if (closed) return;
            setBusy(false, null);
            if (error != null) {
                loading = true; encoding.setSelectedItem(content.charset().name()); loading = false;
                failure(error);
            } else {
                selectedEncoding = charset;
                apply(loaded.getKey(), loaded.getValue());
                editor.setCaretPosition(Math.min(caret, editor.getDocument().getLength()));
            }
        }));
    }
    private void review(boolean saving) {
        if (busy || closed || !dirty()) return;
        String edited = editor.getText();
        setBusy(true, "正在计算差异…");
        TextContent format = content;
        byte[] previous = original.bytes();
        record Review(List<TextDiff.Change> changes, byte[] bytes, TextContent decoded) {}
        CompletableFuture.supplyAsync(() -> {
            try {
                if (!Arrays.equals(previous, format.encode(format.text())))
                    throw new java.io.IOException("当前编码无法还原原始字节，请更换编码后再保存");
                byte[] bytes = format.encode(edited);
                var decoded = TextContent.decode(bytes, format.charset());
                if (!decoded.text().equals(edited)) throw new java.io.IOException("保存后内容会发生变化，请检查文件编码");
                return new Review(TextDiff.compare(format.text(), edited), bytes, decoded);
            } catch (java.nio.charset.CharacterCodingException invalid) {
                throw new CompletionException(new java.io.IOException("有字符无法用 " + format.charset().name() + " 表示", invalid));
            } catch (Exception invalid) { throw new CompletionException(invalid); }
        }, executor).whenComplete((review, error) -> SwingUtilities.invokeLater(() -> {
            if (closed) return;
            if (error != null) { setBusy(false, null); failure(error); return; }
            boolean confirmed = showDiff(edited, review.changes(), saving);
            if (closed) return;
            if (confirmed && saving) write(review.bytes(), review.decoded());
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
    private void write(byte[] bytes, TextContent decoded) {
        setBusy(true, "正在保存…");
        FileStore.Loaded previous = original;
        CompletableFuture.supplyAsync(() -> {
            try {
                String backup = store.write(file, previous, bytes);
                return Map.entry(new FileStore.Loaded(bytes, FileStore.hash(bytes), previous.localTarget()), Objects.toString(backup, ""));
            } catch (Exception error) { throw new CompletionException(error); }
        }, executor).whenComplete((result, error) -> SwingUtilities.invokeLater(() -> {
            if (closed) return;
            setBusy(false, null);
            if (error != null) failure(error);
            else {
                int caret = editor.getCaretPosition();
                apply(result.getKey(), decoded);
                editor.setCaretPosition(Math.min(caret, editor.getDocument().getLength()));
                status.setText("已保存 · 备份 " + result.getValue()); status.setToolTipText(result.getValue());
            }
        }));
    }
    private void failure(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException) && error.getCause() != null) error = error.getCause();
        String explanation = FilePreviewPlugin.message(error);
        status.setText("操作失败 · " + explanation);
        JTextArea message = new JTextArea(explanation);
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
