package com.jlshell.preview;

import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.host.HostExtensions.FileRef;
import com.jlshell.plugin.api.lifecycle.Registration;
import com.jlshell.preview.LargeTextSource.Hit;
import com.jlshell.preview.LargeTextSource.Page;

import java.awt.*;
import java.awt.event.*;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.*;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import static com.jlshell.preview.PreviewBar.*;

/** A read-only window onto a local or remote file. Only the current page lives in the Swing document. */
final class PagedTextView extends JPanel implements AutoCloseable {
    private final LargeTextSource source;
    private final ExecutorService workers;
    private final RSyntaxTextArea editor;
    private final Box actions = Box.createHorizontalBox();
    private final JTextField query = new JTextField();
    private final JPanel search = strip(true);
    private final JLabel matches = muted("");
    private final JLabel summary = muted("");
    private final JLabel placeholder = muted("正在读取…");
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final JToggleButton follow = new JToggleButton("跟随尾部");
    private final JButton edit = new JButton("编辑…");
    private final JButton first = new JButton("首部");
    private final JButton previous = tool(Glyph.UP, "上一页");
    private final JButton next = tool(Glyph.DOWN, "下一页");
    private final JButton last = new JButton("尾部");
    private final JSlider progress = new JSlider(0, 1000, 0);
    private final JComboBox<String> encoding = new JComboBox<>(new String[]{
            "自动识别", "UTF-8", "GB18030", "UTF-16LE", "UTF-16BE", "ISO-8859-1"});
    private final java.util.List<Registration> subscriptions = new ArrayList<>();
    private final Timer polling = new Timer(1000, e -> poll());
    private final Timer typing = new Timer(140, e -> highlight());
    private final org.fife.ui.rtextarea.RTextScrollPane scroll;
    private Page page;
    private Future<?> job;
    private int revision;
    private int failures;
    private int ticks;
    private boolean adjusting;
    private boolean searching;
    private boolean showingRange;
    private boolean closed;

    PagedTextView(FileRef file, FileStore store, ProgramPluginContext context, ExecutorService workers,
                  boolean live, Consumer<TextEditor> onEdit) {
        super(new BorderLayout());
        this.workers = workers;
        source = new LargeTextSource(file, context);
        setName("preview.paged");
        editor = CodeEditors.create(file.name(), false);
        if (live) stylePlainLog();
        editor.setCodeFoldingEnabled(false);
        scroll = CodeEditors.scroll(editor);
        scroll.getGutter().setToolTipText("当前页行号");
        placeholder.setHorizontalAlignment(SwingConstants.CENTER);
        content.add(placeholder, "placeholder");
        content.add(scroll, "page");
        add(content);
        add(search, BorderLayout.NORTH);
        buildSearch();
        buildActions();
        buildFooter();
        installNavigation();
        edit.addActionListener(e -> {
            pause();
            edit.setEnabled(false);
            var charset = charset();
            record Snapshot(FileStore.Loaded loaded, TextContent text) {}
            submit("读取可编辑内容…", () -> {
                var loaded = store.read(file, FileStore.TEXT_LIMIT);
                return new Snapshot(loaded, TextContent.decode(loaded.bytes(), charset));
            }, snapshot -> onEdit.accept(new TextEditor(file, store, snapshot.loaded(), snapshot.text(), context, workers)));
        });
        if (context.fonts().available()) subscriptions.add(context.fonts().onTerminalFontChanged(font ->
                SwingUtilities.invokeLater(() -> { if (!closed) CodeEditors.font(editor, font); })));
        subscriptions.add(context.themeNameProperty().subscribe(theme -> SwingUtilities.invokeLater(() -> {
            if (closed) return;
            CodeEditors.theme(editor);
            highlight();
        })));
        follow.setSelected(live);
        followStyle();
        load(live ? -1 : 0);
    }

    JComponent actions() { return actions; }

    private void stylePlainLog() {
        if (org.fife.ui.rsyntaxtextarea.SyntaxConstants.SYNTAX_STYLE_NONE.equals(editor.getSyntaxEditingStyle())) {
            PreviewTokens.install(editor, PreviewTokens.LOG);
            CodeEditors.theme(editor);
        }
    }

    private void buildActions() {
        var find = tool(Glyph.SEARCH, "全文查找 (⌘ / Ctrl + F)");
        find.setName("preview.find");
        find.addActionListener(e -> openSearch());
        var wrap = tool(Glyph.WRAP, "自动换行");
        wrap.setModel(new JToggleButton.ToggleButtonModel());
        wrap.addActionListener(e -> editor.setLineWrap(wrap.isSelected()));
        var reload = tool(Glyph.RELOAD, "重新加载");
        reload.setName("preview.reload");
        reload.addActionListener(e -> load(currentOffset()));
        follow.setName("preview.follow");
        follow.setToolTipText("每秒检查文件变化，显示最新内容。向上滚动、选中文本或全文查找会暂停。");
        follow.addActionListener(e -> {
            if (follow.isSelected()) {
                failures = 0;
                stylePlainLog();
                followStyle();
                load(-1);
            } else {
                followStyle();
                if (page != null) cancel();
            }
        });
        edit.setName("preview.edit");
        edit.setToolTipText("编辑完整文件（最多 1 MiB、20,000 行）");
        edit.setVisible(false);
        edit.putClientProperty("jlshell.settingsControl", true);
        actions.add(find);
        actions.add(wrap);
        actions.add(reload);
        actions.add(Box.createHorizontalStrut(8));
        actions.add(follow);
        actions.add(Box.createHorizontalStrut(6));
        actions.add(edit);
    }

    private void buildFooter() {
        var bar = strip(false);
        var pager = Box.createHorizontalBox();
        first.setName("preview.first"); last.setName("preview.last");
        previous.setName("preview.previous"); next.setName("preview.next");
        for (var button : new JButton[]{first, previous, next, last}) {
            button.putClientProperty("JButton.buttonType", "toolBarButton");
            button.setEnabled(false);
            pager.add(button);
        }
        first.addActionListener(e -> navigate(0));
        previous.addActionListener(e -> navigate(Math.max(0, page.start() - 1)));
        next.addActionListener(e -> navigate(page.end()));
        last.addActionListener(e -> navigate(-1));
        progress.setName("preview.seek");
        progress.setVisible(false);
        progress.setOpaque(false);
        progress.setPreferredSize(new Dimension(100, 26));
        progress.setMaximumSize(new Dimension(128, 30));
        progress.getAccessibleContext().setAccessibleName("按字节位置跳转");
        progress.setToolTipText("拖动到文件的任意位置");
        progress.addChangeListener(e -> {
            if (adjusting || page == null) return;
            long offset = page.stamp().size() * progress.getValue() / 1000;
            if (progress.getValueIsAdjusting()) {
                pause();
                status("跳转至 " + bytes(offset));
            } else navigate(progress.getValue() == 1000 ? -1 : offset);
        });
        pager.add(Box.createHorizontalStrut(4));
        pager.add(progress);
        bar.add(pager, BorderLayout.WEST);
        summary.setName("preview.range");
        summary.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                if (showingRange) refreshSummary();
            }
        });
        bar.add(summary);
        encoding.setName("preview.encoding");
        encoding.setToolTipText("选择编码后重新加载当前页");
        encoding.getAccessibleContext().setAccessibleName("文件编码");
        encoding.putClientProperty("JComponent.sizeVariant", "small");
        encoding.putClientProperty("jlshell.ideaForm", false);
        encoding.addActionListener(e -> load(currentOffset()));
        bar.add(encoding, BorderLayout.EAST);
        add(bar, BorderLayout.SOUTH);
    }

    private void installNavigation() {
        scroll.addMouseWheelListener(e -> {
            if (e.getPreciseWheelRotation() < 0 && !e.isShiftDown()) pause();
        });
        scroll.getVerticalScrollBar().addAdjustmentListener(e -> {
            if (e.getValueIsAdjusting()) pause();
        });
        editor.addCaretListener(e -> { if (!adjusting && e.getDot() != e.getMark()) pause(); });
        editor.addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                int key = e.getKeyCode();
                if (key == KeyEvent.VK_UP || key == KeyEvent.VK_PAGE_UP || key == KeyEvent.VK_HOME) pause();
                if (e.getModifiersEx() != 0) return;
                var bar = scroll.getVerticalScrollBar();
                if (key == KeyEvent.VK_PAGE_UP && bar.getValue() == 0 && previous.isEnabled()) {
                    previous.doClick(0);
                    e.consume();
                } else if (key == KeyEvent.VK_PAGE_DOWN && bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum()
                        && next.isEnabled()) {
                    next.doClick(0);
                    e.consume();
                }
            }
        });
    }

    private void buildSearch() {
        search.setVisible(false);
        query.setName("preview.query");
        query.putClientProperty("JTextField.placeholderText", "查找关键词，Enter 搜索整个文件");
        query.putClientProperty("JTextField.leadingIcon", Glyph.SEARCH);
        query.putClientProperty("JTextField.showClearButton", true);
        query.getAccessibleContext().setAccessibleName("全文查找");
        typing.setRepeats(false);
        query.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { changed(); }
            @Override public void removeUpdate(DocumentEvent e) { changed(); }
            @Override public void changedUpdate(DocumentEvent e) { changed(); }
            private void changed() {
                if (searching) cancel();
                typing.restart();
            }
        });
        query.addActionListener(e -> find(true));
        query.registerKeyboardAction(e -> find(false), KeyStroke.getKeyStroke("shift ENTER"), WHEN_FOCUSED);
        var controls = Box.createHorizontalBox();
        controls.add(matches);
        controls.add(Box.createHorizontalStrut(6));
        var back = tool(Glyph.UP, "上一处 (Shift + Enter)");
        back.setName("preview.search.previous");
        var forward = tool(Glyph.DOWN, "下一处 (Enter)");
        forward.setName("preview.search.next");
        var close = tool(Glyph.CLOSE, "结束查找 (Esc)");
        back.addActionListener(e -> find(false));
        forward.addActionListener(e -> find(true));
        close.addActionListener(e -> closeSearch());
        controls.add(back); controls.add(forward); controls.add(close);
        search.add(query);
        search.add(controls, BorderLayout.EAST);
        int menu = GraphicsEnvironment.isHeadless() ? InputEvent.CTRL_DOWN_MASK
                : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        registerKeyboardAction(e -> openSearch(), KeyStroke.getKeyStroke(KeyEvent.VK_F, menu),
                WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
    }

    private void openSearch() {
        boolean atTail = follow.isSelected();
        pause();
        var selected = editor.getSelectedText();
        if (selected != null && selected.length() <= 256 && !selected.contains("\n")) query.setText(selected);
        search.setVisible(true);
        registerKeyboardAction(e -> closeSearch(), KeyStroke.getKeyStroke("ESCAPE"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        registerKeyboardAction(e -> find(true), KeyStroke.getKeyStroke("F3"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        registerKeyboardAction(e -> find(false), KeyStroke.getKeyStroke("shift F3"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        if (atTail) SwingUtilities.invokeLater(() -> {
            var bar = scroll.getVerticalScrollBar();
            if (!closed && search.isVisible()) bar.setValue(bar.getMaximum());
        });
        query.requestFocusInWindow();
        query.selectAll();
        highlight();
    }

    private void closeSearch() {
        if (searching) cancel();
        typing.stop();
        search.setVisible(false);
        unregisterKeyboardAction(KeyStroke.getKeyStroke("ESCAPE"));
        unregisterKeyboardAction(KeyStroke.getKeyStroke("F3"));
        unregisterKeyboardAction(KeyStroke.getKeyStroke("shift F3"));
        highlight();
        editor.requestFocusInWindow();
    }

    private void highlight() {
        String term = search.isVisible() ? query.getText() : "";
        int count = SearchHighlights.mark(editor, term.length() <= 4096 ? term : "");
        matches.setText(term.isEmpty() ? "" : term.length() > 4096 ? "关键词过长" : "本页 " + count);
    }

    private void find(boolean forward) {
        String term = query.getText();
        if (page == null || term.isEmpty() || term.length() > 4096) return;
        typing.stop();
        pause();
        highlight();
        if (SearchHighlights.selectOnPage(editor, forward)) {
            cancel();
            scrollToMatch();
            return;
        }
        var snapshot = page;
        long start = snapshot.offset(forward ? editor.getSelectionEnd() : editor.getSelectionStart());
        if (!forward) start--;
        long from = start;
        record Result(Page page, Hit hit, boolean wrapped) {}
        submit("全文查找中…", () -> {
            var stamp = source.stat();
            var charset = snapshot.charset();
            Hit hit = source.searchWrapped(stamp, charset, term, from, forward);
            if (hit == null) return new Result(snapshot, null, false);
            boolean wrapped = forward ? hit.offset() < from : hit.offset() > from;
            boolean visible = stamp.equals(snapshot.stamp()) && hit.offset() >= snapshot.start()
                    && hit.offset() + hit.length() <= snapshot.end();
            return new Result(visible ? snapshot : source.page(stamp, hit, charset), hit, wrapped);
        }, result -> {
            if (result.hit() == null) {
                highlight();
                matches.setText("全文未找到");
                return;
            }
            showPage(result.page(), false, result.hit());
            if (result.wrapped()) matches.setText("已循环  ·  " + matches.getText());
        });
        searching = true;
        matches.setText("查找中…");
    }

    private Charset charset() {
        return encoding.getSelectedIndex() == 0 ? null : Charset.forName((String) encoding.getSelectedItem());
    }

    private long currentOffset() {
        return follow.isSelected() ? -1 : page == null ? 0 : page.start();
    }

    private void navigate(long offset) {
        pause();
        load(offset);
    }

    private void load(long offset) {
        Charset selected = charset();
        submit("正在读取…", () -> source.page(source.stat(), offset, selected),
                value -> showPage(value, offset < 0, null));
    }

    @Override public void addNotify() {
        super.addNotify();
        if (follow.isSelected() && !closed) polling.start();
    }

    @Override public void removeNotify() {
        polling.stop();
        super.removeNotify();
    }

    private void followStyle() {
        boolean live = follow.isSelected();
        follow.setText(live ? "实时跟随" : "跟随尾部");
        follow.setForeground(live ? CodeEditors.color("formLink", "Label.foreground") : UIManager.getColor("Button.foreground"));
        if (live && isDisplayable() && !closed) polling.start();
        else polling.stop();
    }

    private void pause() {
        if (!follow.isSelected() && !polling.isRunning()) return;
        follow.setSelected(false);
        followStyle();
        if (page != null) cancel();
    }

    void poll() {
        if (closed || !follow.isSelected() || job != null) return;
        Page snapshot = page;
        boolean verify = ++ticks % 10 == 0;
        Charset selected = charset();
        submit(null, () -> {
            var stamp = source.stat();
            if (snapshot != null && stamp.equals(snapshot.stamp()) && snapshot.end() == stamp.size()
                    && (!verify || source.tailMatches(snapshot))) return snapshot;
            return source.tail(stamp, snapshot, selected);
        }, value -> {
            if (value != snapshot) showPage(value, true, null);
        });
    }

    private void showPage(Page value, boolean end, Hit hit) {
        adjusting = true;
        try {
            if (page == null) cards.show(content, "page");
            boolean changed = page != value;
            page = value;
            if (changed) {
                editor.setText(value.text());
                editor.discardAllEdits();
            }
            long size = value.stamp().size();
            boolean before = value.start() > 0;
            boolean after = value.end() < size;
            first.setEnabled(before || end);
            last.setEnabled(after || !end);
            previous.setEnabled(before);
            next.setEnabled(after);
            progress.setVisible(before || after);
            progress.setValue(size == 0 ? 0 : (int) ((after ? value.start() : size) * 1000 / size));
            edit.setVisible(size <= FileStore.TEXT_LIMIT);
            highlight();
            if (hit == null) editor.setCaretPosition(end ? value.text().length() : 0);
            else {
                editor.select(value.index(hit.offset()), value.index(hit.offset() + hit.length()));
                editor.getCaret().setSelectionVisible(true);
            }
            int position = editor.getCaretPosition();
            // A search keeps keyboard focus in the query. Explicitly scroll the editor after layout.
            SwingUtilities.invokeLater(() -> {
                if (closed || page != value || position != editor.getCaretPosition()) return;
                if (hit != null) scrollToMatch();
                else {
                    var bar = scroll.getVerticalScrollBar();
                    bar.setValue(end ? bar.getMaximum() : 0);
                    scroll.getHorizontalScrollBar().setValue(0);
                }
            });
            refreshSummary();
        } finally { adjusting = false; }
    }

    private void scrollToMatch() {
        try {
            var bounds = editor.modelToView2D(editor.getSelectionStart());
            if (bounds != null) editor.scrollRectToVisible(bounds.getBounds());
        } catch (javax.swing.text.BadLocationException ignored) { }
    }

    private static String bytes(long size) {
        if (size < 1024) return size + " B";
        if (size < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KiB", size / 1024.0);
        return String.format(Locale.ROOT, "%.2f MiB", size / 1048576.0);
    }

    private void refreshSummary() {
        if (page == null) return;
        long size = page.stamp().size();
        String range = page.start() == 0 && page.end() == size ? bytes(size)
                : bytes(page.start()) + " – " + bytes(page.end()) + " / " + bytes(size);
        String label = range + "   ·   只读   ·   " + page.charset().name();
        int width = summary.getWidth();
        var metrics = summary.getFontMetrics(summary.getFont());
        if (width > 0 && metrics.stringWidth(label) > width) {
            label = "只读  ·  " + bytes(size) + "  ·  " + page.charset().name();
            if (metrics.stringWidth(label) > width) label = "只读  ·  " + bytes(size);
        }
        showingRange = true;
        summary.setText(label);
        summary.setToolTipText("当前页字节范围 [" + page.start() + ", " + page.end() + ")，共 " + size
                + " 字节，" + page.charset().name() + "。左侧行号从当前页开始。");
    }

    private void status(String text) {
        showingRange = false;
        summary.setText(text);
        summary.setToolTipText(text);
        if (page == null) placeholder.setText(text);
    }

    private void cancel() {
        ++revision;
        if (job == null) return;
        job.cancel(true);
        job = null;
        searching = false;
        edit.setEnabled(true);
        refreshSummary();
    }

    /** Superseded reads and delayed callbacks must never replace a newer page or a user's selection. */
    private <T> void submit(String message, Callable<T> request, Consumer<T> display) {
        if (closed || workers.isShutdown()) return;
        cancel();
        int id = revision;
        if (message != null) {
            status(message);
            edit.setEnabled(false);
        }
        try {
            job = workers.submit(() -> read(id, message, request, display));
        } catch (RejectedExecutionException stopping) {
            if (!workers.isShutdown()) throw stopping;
        }
    }

    private <T> void read(int id, String message, Callable<T> request, Consumer<T> display) {
        try {
            var value = request.call();
            SwingUtilities.invokeLater(() -> {
                if (closed || revision != id) return;
                job = null;
                searching = false;
                edit.setEnabled(true);
                if (failures > 0 || message != null) refreshSummary();
                failures = 0;
                display.accept(value);
            });
        } catch (Exception error) {
            SwingUtilities.invokeLater(() -> {
                if (closed || revision != id) return;
                job = null;
                edit.setEnabled(true);
                if (error instanceof FileStore.EditLimit) {
                    edit.setVisible(false);
                    status(error.getMessage());
                    return;
                }
                if (searching) matches.setText("查找失败");
                searching = false;
                // Allow short gaps during log rotation. Bound retries after disconnect.
                if (++failures >= 3 || page == null && message != null) pause();
                status("读取失败 · " + FilePreviewPlugin.message(error));
            });
        }
    }

    @Override public void close() {
        closed = true;
        polling.stop();
        typing.stop();
        cancel();
        subscriptions.forEach(Registration::close);
        subscriptions.clear();
        page = null;
        editor.discardAllEdits();
    }
}
