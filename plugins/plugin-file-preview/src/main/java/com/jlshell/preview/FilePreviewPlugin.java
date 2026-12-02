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
    public String version() { return "1.0.0"; }
    public String author() { return "JLShell"; }
    public String minHostVersionInclusive() { return "0.2.4"; }
    public String description() { return "本地与 SFTP 文本高亮、保存前对比和常用图片预览。"; }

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
        return !file.directory() && (image(file.name()) || file.size() <= FileStore.TEXT_LIMIT || textName(file.name()));
    }
    static boolean image(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 && IMAGES.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }
    private static boolean textName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.matches(".*\\.(txt|log|conf|config|ini|json|xml|yml|yaml|toml|properties|csv|md|java|py|sh|js|ts|html|css|sql|svg)$");
    }
    private CompletableFuture<JComponent> create(FileRef file, ProgramPluginContext context, FileStore store) {
        if (!active) return CompletableFuture.failedFuture(new IllegalStateException("插件已停用"));
        var result = new CompletableFuture<JComponent>();
        CompletableFuture.supplyAsync(() -> {
            try {
                boolean picture = image(file.name());
                var loaded = store.read(file, picture ? FileStore.IMAGE_LIMIT : FileStore.TEXT_LIMIT);
                Object decoded = picture ? ImagePreview.decode(loaded.bytes()) : TextContent.decode(loaded.bytes(), null);
                return Map.entry(loaded, decoded);
            } catch (Exception error) { throw new CompletionException(error); }
        }, executor).whenComplete((loaded, error) -> SwingUtilities.invokeLater(() -> {
            if (!active) {
                if (loaded != null && loaded.getValue() instanceof ImagePreview.Decoded picture) picture.image().flush();
                result.completeExceptionally(new IllegalStateException("插件已停用"));
                return;
            }
            try {
                JComponent body;
                if (error != null) {
                    var text = new JTextArea("无法打开文件\n\n" + message(error));
                    text.setEditable(false); text.setLineWrap(true); text.setWrapStyleWord(true);
                    body = new JScrollPane(text);
                } else if (loaded.getValue() instanceof ImagePreview.Decoded picture) body = new ImagePreview(picture);
                else body = new TextEditor(file, store, loaded.getKey(), (TextContent) loaded.getValue(), context, executor);
                var pane = new PreviewPane(file, body);
                views.add(pane);
                result.complete(pane);
            } catch (Throwable failedView) { result.completeExceptionally(failedView); }
        }));
        return result;
    }
    private static String message(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException) && error.getCause() != null) error = error.getCause();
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
        private final JComponent body;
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
        PreviewPane(FileRef file, JComponent body) {
            super(new BorderLayout(0, 10));
            this.body = body;
            setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
            var path = new JLabel((file.remote() ? "SFTP  ·  " : "本地  ·  ") + file.path());
            path.putClientProperty("JLShell.secondaryForeground", true);
            path.putClientProperty("html.disable", true);
            path.setForeground(CodeEditors.color("secondary", "Label.foreground"));
            path.setToolTipText(file.path()); add(path, BorderLayout.NORTH); add(body);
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
            if (body instanceof AutoCloseable resource) {
                try { resource.close(); } catch (Exception ignored) { }
            }
            removeAll();
        }
    }
}
