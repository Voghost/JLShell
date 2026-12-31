package com.jlshell.preview;

import com.jlshell.plugin.api.*;
import com.jlshell.plugin.api.host.HostExtensions.*;
import com.jlshell.plugin.api.lifecycle.Registration;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;

public final class FilePreviewPlugin implements JlShellProgramPlugin {
    private static final Set<String> IMAGES = Set.of("png", "jpg", "jpeg", "gif", "bmp", "wbmp", "tif", "tiff", "webp", "ico");
    private final Set<PreviewPane> views = ConcurrentHashMap.newKeySet();
    private final List<Registration> registrations = new ArrayList<>();
    private ExecutorService executor;
    private volatile boolean active;
    public String id() { return "com.jlshell.file-preview"; }
    public String displayName() { return "文件预览与编辑"; }
    public String version() { return "1.1.2"; }
    public String author() { return "JLShell"; }
    public String minHostVersionInclusive() { return "0.2.4"; }
    public String description() { return "本地与 SFTP 代码高亮、日志跟随与搜索、保存前对比和图片预览。"; }

    public void activate(ProgramPluginContext context) {
        executor = Executors.newVirtualThreadPerTaskExecutor();
        active = true;
        var store = new FileStore(context);
        registrations.add(context.host().registerPreview(new PreviewProvider("common-files", "文件预览与编辑",
                FilePreviewPlugin::accepts,
                file -> create(file, context, store))));
        registrations.add(context.host().registerFileAction(new FileAction("open-preview", "预览 / 编辑…", null, "preview",
                selection -> selection.files().size() == 1 && accepts(selection.files().getFirst()),
                selection -> true, selection -> context.host().openPreview(selection.files().getFirst())
                        .exceptionally(error -> { context.showNotification(message(error), NotificationLevel.ERROR); return null; }))));
    }
    private static boolean accepts(FileRef file) {
        return !file.directory() && (image(file.name()) || file.size() <= FileStore.TEXT_LIMIT
                || CodeEditors.isText(file.name()) || !file.name().contains("."));
    }
    static boolean image(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 && IMAGES.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private record Editable(FileStore.Loaded loaded, TextContent content) {}
    private enum Paged { LOG, TEXT }

    private Object load(FileRef file, FileStore store) throws Exception {
        if (image(file.name())) return ImagePreview.decode(store.read(file, FileStore.IMAGE_LIMIT).bytes());
        if (CodeEditors.isLog(file.name()) || (!file.name().contains(".")
                && file.path().replace('\\', '/').contains("/var/log/"))) return Paged.LOG;
        if (file.size() > FileStore.TEXT_LIMIT) return Paged.TEXT;
        try {
            var loaded = store.read(file, FileStore.TEXT_LIMIT);
            return new Editable(loaded, TextContent.decode(loaded.bytes(), null));
        } catch (FileStore.EditLimit largerThanEditor) {
            return Paged.TEXT;
        }
    }

    private CompletableFuture<JComponent> create(FileRef file, ProgramPluginContext context, FileStore store) {
        if (!active) return CompletableFuture.failedFuture(new IllegalStateException("插件已停用"));
        var result = new CompletableFuture<JComponent>();
        var workers = executor;
        CompletableFuture.supplyAsync(() -> {
            try { return load(file, store); }
            catch (Exception error) { throw new CompletionException(error); }
        }, workers).whenComplete((loaded, error) -> SwingUtilities.invokeLater(() -> {
            if (!active || workers != executor || result.isCancelled()) {
                if (loaded instanceof ImagePreview.Decoded picture) picture.image().flush();
                result.completeExceptionally(new IllegalStateException("插件已停用"));
                return;
            }
            try {
                var pane = new PreviewPane(file, context, store);
                if (error != null) {
                    var text = new JTextArea("无法打开文件\n\n" + message(error));
                    text.setBorder(BorderFactory.createEmptyBorder(18, 18, 18, 18));
                    text.setEditable(false); text.setLineWrap(true); text.setWrapStyleWord(true);
                    pane.display(new JScrollPane(text));
                } else if (loaded instanceof ImagePreview.Decoded picture) pane.display(new ImagePreview(picture));
                else if (loaded instanceof Editable edit)
                    pane.display(new TextEditor(file, store, edit.loaded(), edit.content(), context, workers));
                else pane.browse(loaded == Paged.LOG);
                views.add(pane);
                if (!result.complete(pane)) pane.close();
            } catch (Throwable failedView) { result.completeExceptionally(failedView); }
        }));
        return result;
    }
    static String message(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException) && error.getCause() != null) error = error.getCause();
        if (error instanceof java.nio.charset.CharacterCodingException)
            return "无法使用当前编码完整读取文件，请选择其他编码。";
        return Objects.toString(error.getMessage(), error.getClass().getSimpleName());
    }
    public void deactivate() {
        active = false;
        registrations.forEach(Registration::close); registrations.clear();
        if (executor != null) executor.shutdownNow();
        Runnable cleanup = () -> new ArrayList<>(views).forEach(PreviewPane::close);
        if (SwingUtilities.isEventDispatchThread()) cleanup.run();
        else {
            // Finish view cleanup before the host closes this plugin's class loader.
            var finished = new FutureTask<Void>(cleanup, null);
            SwingUtilities.invokeLater(finished);
            boolean interrupted = false;
            try {
                while (true) {
                    try { finished.get(); break; }
                    catch (InterruptedException stopping) { interrupted = true; }
                }
            } catch (ExecutionException error) { throw new IllegalStateException("插件窗口清理失败", error.getCause()); }
            finally { if (interrupted) Thread.currentThread().interrupt(); }
        }
    }
    private final class PreviewPane extends JPanel implements AutoCloseable {
        private final FileRef file;
        private final ProgramPluginContext context;
        private final FileStore store;
        private JComponent body;
        private Window window;
        private boolean closed;
        private final WindowAdapter closing = new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                if (body instanceof TextEditor editor) {
                    if (editor.busy()) return;
                    if (editor.dirty() && PreviewDialog.show(PreviewPane.this, "放弃未保存的修改并关闭？",
                            "关闭文件", JOptionPane.QUESTION_MESSAGE, "放弃修改", "继续编辑") != 0) return;
                }
                window.dispose();
            }
        };
        PreviewPane(FileRef file, ProgramPluginContext context, FileStore store) {
            super(new BorderLayout());
            this.file = file;
            this.context = context;
            this.store = store;
        }
        private void browse(boolean follow) {
            if (closed || !active) return;
            if (body instanceof TextEditor editor) {
                if (editor.busy()) return;
                if (editor.dirty()) {
                    PreviewDialog.show(this, "请先保存修改或重新加载文件，再跟随日志。", "仍有未保存的修改",
                            JOptionPane.INFORMATION_MESSAGE, "继续编辑");
                    return;
                }
            }
            var selected = body instanceof TextEditor editor ? editor.selectedEncoding() : null;
            display(new PagedTextView(file, store, context, executor, follow, selected, this::display));
        }
        private void display(JComponent view) {
            releaseBody();
            body = view;
            JComponent actions = view instanceof TextEditor text ? text.actions()
                    : view instanceof PagedTextView browser ? browser.actions()
                    : view instanceof ImagePreview picture ? picture.actions() : Box.createHorizontalBox();
            if (view instanceof TextEditor) {
                var follow = new JButton("跟随");
                follow.putClientProperty("jlshell.settingsControl", true);
                follow.setName("preview.follow");
                follow.setToolTipText("切换至只读预览并实时跟随文件尾部");
                follow.addActionListener(e -> browse(true));
                actions.add(follow, 0);
            }
            add(PreviewBar.header(file, actions), BorderLayout.NORTH);
            add(body);
            revalidate();
            repaint();
        }
        @Override public void addNotify() {
            super.addNotify();
            window = SwingUtilities.getWindowAncestor(this);
            if (window instanceof JDialog dialog) {
                dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
                window.addWindowListener(closing);
            }
        }
        public void close() {
            if (closed) return;
            closed = true;
            views.remove(this);
            if (window != null) { window.removeWindowListener(closing); window.dispose(); }
            releaseBody();
        }
        private void releaseBody() {
            if (body instanceof AutoCloseable resource) {
                try { resource.close(); } catch (Exception ignored) { }
            }
            removeAll();
        }
    }
}
