package com.jlshell.preview;

import com.jlshell.plugin.api.*;
import com.jlshell.plugin.api.host.HostExtensions;
import com.jlshell.plugin.api.ui.*;
import com.jlshell.program.api.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.swing.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class FilePreviewTest {
    @TempDir Path temporary;
    @Test void preservesEncodingBomMixedNewlinesAndFinalNewline() throws Exception {
        byte[] original = "配置=测试\r\nnext=yes\nlast=x\r".getBytes(StandardCharsets.UTF_8);
        var text = TextContent.decode(original, null);
        assertArrayEquals(original, text.encode(text.text()));
        assertEquals("配置=更新\r\nnext=yes\nlast=x\r", new String(text.encode(text.text().replace("测试", "更新")), StandardCharsets.UTF_8));
        assertEquals("配置=测试\r\nadded=1\r\nnext=yes\nlast=x\r", new String(text.encode(text.text().replace("next=", "added=1\nnext=")), StandardCharsets.UTF_8));
        byte[] body = "你好\r\nlast".getBytes(StandardCharsets.UTF_16LE);
        byte[] bom = new byte[body.length + 2]; bom[0] = (byte) 255; bom[1] = (byte) 254;
        System.arraycopy(body, 0, bom, 2, body.length);
        var utf16 = TextContent.decode(bom, null);
        assertArrayEquals(bom, utf16.encode(utf16.text()));
        var gbk = Charset.forName("GB18030");
        byte[] chinese = "中文配置，无末尾换行".getBytes(gbk);
        var legacy = TextContent.decode(chinese, null);
        assertEquals(gbk, legacy.charset());
        assertArrayEquals(chinese, legacy.encode(legacy.text()));
    }
    @Test void rejectsBinaryOversizedTextAndUnrepresentableEdits() throws Exception {
        assertThrows(IOException.class, () -> TextContent.decode(new byte[]{1, 0, 2}, null));
        assertThrows(IOException.class, () -> TextContent.decode("\n".repeat(20000).getBytes(), null));
        assertThrows(IOException.class, () -> TextContent.decode("ascii".getBytes(), StandardCharsets.ISO_8859_1).encode("中文"));
        assertThrows(IOException.class, () -> FileStore.checkSize(new byte[FileStore.TEXT_LIMIT + 1], FileStore.TEXT_LIMIT));
    }
    @Test void localSaveCreatesBackupAndDetectsConflicts() throws Exception {
        Path path = temporary.resolve("settings.conf");
        Files.writeString(path, "before\n");
        var file = ref(path);
        var store = new FileStore(null);
        var loaded = store.read(file, FileStore.TEXT_LIMIT);
        Path backup = Path.of(store.write(file, loaded, "after\n".getBytes()));
        assertEquals("before\n", Files.readString(backup));
        assertEquals("after\n", Files.readString(path));
        assertThrows(IOException.class, () -> store.write(file, loaded, "stale".getBytes()));
        assertEquals("after\n", Files.readString(path));
    }
    @Test void preservesSymlinkAndRejectsChangedLinkTarget() throws Exception {
        Path target = temporary.resolve("target"); Files.writeString(target, "old");
        Path link = temporary.resolve("link");
        try { Files.createSymbolicLink(link, target); }
        catch (UnsupportedOperationException | IOException unsupported) { Assumptions.abort("Symbolic links unavailable"); }
        var store = new FileStore(null); var loaded = store.read(ref(link), FileStore.TEXT_LIMIT);
        store.write(ref(link), loaded, "new".getBytes());
        assertTrue(Files.isSymbolicLink(link)); assertEquals("new", Files.readString(target));
        Path another = temporary.resolve("other"); Files.writeString(another, "old");
        Files.delete(link); Files.createSymbolicLink(link, another);
        assertThrows(IOException.class, () -> store.write(ref(link), loaded, "wrong".getBytes()));
        assertEquals("old", Files.readString(another));
    }
    @Test void remoteWritesCarryExpectedHashAndBackupFlag() throws Exception {
        byte[] bytes = "remote".getBytes();
        var saved = new AtomicReference<ProgramFileService.WriteRequest>();
        ProgramFileService files = proxy(ProgramFileService.class, (method, args) -> switch (method) {
            case "stat" -> CompletableFuture.completedFuture(new ProgramFileService.File("a", "/a", bytes.length, false, "", null));
            case "readRange" -> CompletableFuture.completedFuture(Arrays.copyOfRange(bytes, ((Long) args[1]).intValue(), Math.min(bytes.length, ((Long) args[1]).intValue() + (Integer) args[2])));
            case "write" -> {
                var request = (ProgramFileService.WriteRequest) args[0]; saved.set(request);
                yield CompletableFuture.completedFuture(new ProgramFileService.WriteResult("/a", request.expectedSha256(), "next", "/a.bak", request.content().length));
            }
            default -> throw new UnsupportedOperationException(method);
        });
        ProgramWorkspaceService workspace = proxy(ProgramWorkspaceService.class, (method, args) -> files);
        ProgramPluginContext context = proxy(ProgramPluginContext.class, (method, args) -> workspace);
        var store = new FileStore(context);
        var file = new HostExtensions.FileRef("session", "/a", "a", false, bytes.length);
        var loaded = store.read(file, FileStore.TEXT_LIMIT);
        assertEquals("/a.bak", store.write(file, loaded, "edit".getBytes()));
        assertEquals(FileStore.hash(bytes), saved.get().expectedSha256());
        assertTrue(saved.get().backup()); assertFalse(saved.get().createOnly());
    }
    @Test void boundedDiffFindsInsertDeleteAndReplacement() {
        assertTrue(TextDiff.compare("same", "same").isEmpty());
        assertEquals(new TextDiff.Change(1, 1, 1, 1), TextDiff.compare("a\nb\nc", "a\nchanged\nc").getFirst());
        assertEquals(0, TextDiff.compare("a\nb", "a\nx\nb").getFirst().oldCount());
        assertEquals(0, TextDiff.compare("a\nx\nb", "a\nb").getFirst().newCount());
        assertEquals(1, TextDiff.compare("old\n".repeat(3000), "new\n".repeat(3000)).size());
    }
    @Test void decodesCommonImagesAndRejectsInvalidInput() throws Exception {
        for (String format : List.of("png", "jpeg", "gif", "bmp", "tiff")) {
            var image = new BufferedImage(32, 16, BufferedImage.TYPE_INT_RGB);
            var bytes = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(image, format, bytes));
            var decoded = ImagePreview.decode(bytes.toByteArray());
            assertEquals(32, decoded.width(), format); assertEquals(16, decoded.height(), format);
        }
        assertThrows(IOException.class, () -> ImagePreview.decode("not image".getBytes()));
    }
    @Test void pluginContributesMenusAndCreatesCloseablePreview() throws Exception {
        Path path = temporary.resolve("sample.json"); Files.writeString(path, "{\"hello\":true}");
        var provider = new AtomicReference<HostExtensions.PreviewProvider>();
        var action = new AtomicReference<HostExtensions.FileAction>();
        HostExtensions host = proxy(HostExtensions.class, (method, args) -> {
            if (method.equals("registerPreview")) provider.set((HostExtensions.PreviewProvider) args[0]);
            if (method.equals("registerFileAction")) action.set((HostExtensions.FileAction) args[0]);
            return com.jlshell.plugin.api.lifecycle.Registration.noop();
        });
        ProgramPluginContext context = proxy(ProgramPluginContext.class, (method, args) -> switch (method) {
            case "host" -> host;
            case "fonts" -> PluginFonts.unavailable();
            case "themeNameProperty" -> ObservableValue.constant("Light");
            default -> null;
        });
        var plugin = new FilePreviewPlugin(); plugin.activate(context);
        try {
            assertEquals(HostExtensions.MenuPlacement.PLUGIN_SUBMENU, action.get().placement());
            assertTrue(provider.get().accepts().test(ref(path)));
            var pane = provider.get().create().apply(ref(path)).get(10, TimeUnit.SECONDS);
            assertInstanceOf(AutoCloseable.class, pane);
            SwingUtilities.invokeAndWait(() -> {
                var editor = findEditor(pane);
                assertNotNull(editor);
                assertTrue(editor.isEditable());
                assertEquals("text/json", editor.getSyntaxEditingStyle());
                assertEquals(UIManager.getColor("TextArea.background"), editor.getBackground());
                var oldBackground = UIManager.get("JLShell.formBackground");
                try {
                    var dark = new java.awt.Color(25, 26, 28);
                    UIManager.put("JLShell.formBackground", dark);
                    CodeEditors.theme(editor);
                    assertEquals(dark, editor.getBackground());
                    var scroll = (org.fife.ui.rtextarea.RTextScrollPane) SwingUtilities.getAncestorOfClass(
                            org.fife.ui.rtextarea.RTextScrollPane.class, editor);
                    assertEquals(dark, scroll.getGutter().getBackground());
                    assertEquals("{\"hello\":true}", editor.getText());
                } finally { UIManager.put("JLShell.formBackground", oldBackground); }
                assertDoesNotThrow(((AutoCloseable) pane)::close);
            });
        } finally { plugin.deactivate(); }
    }
    @Test void shellPreviewSupportsFindWrapAndDirtyState() throws Exception {
        var file = ref(temporary.resolve(".bashrc"));
        byte[] bytes = "export A=1\nexport B=2".getBytes(StandardCharsets.UTF_8);
        var content = TextContent.decode(bytes, null);
        ProgramPluginContext context = proxy(ProgramPluginContext.class, (method, args) -> switch (method) {
            case "fonts" -> PluginFonts.unavailable();
            case "themeNameProperty" -> ObservableValue.constant("Dark");
            default -> null;
        });
        SwingUtilities.invokeAndWait(() -> {
            try (var panel = new TextEditor(file, null, new FileStore.Loaded(bytes, "", null), content,
                    context, Runnable::run)) {
                var editor = findEditor(panel);
                assertEquals("text/unix", editor.getSyntaxEditingStyle());
                var actions = Arrays.stream(panel.actions().getComponents()).filter(JButton.class::isInstance)
                        .map(JButton.class::cast).toList();
                var save = actions.stream().filter(b -> "保存…".equals(b.getText())).findFirst().orElseThrow();
                assertFalse(save.isEnabled());
                actions.stream().filter(b -> "自动换行".equals(b.getToolTipText())).findFirst().orElseThrow().doClick(0);
                assertTrue(editor.getLineWrap());
                editor.select(0,6);
                actions.stream().filter(b -> b.getToolTipText()!=null && b.getToolTipText().startsWith("查找"))
                        .findFirst().orElseThrow().doClick(0);
                var search = (JPanel) ((java.awt.BorderLayout) panel.getLayout()).getLayoutComponent(java.awt.BorderLayout.NORTH);
                assertTrue(search.isVisible());
                var query = (JTextField) ((java.awt.BorderLayout) search.getLayout()).getLayoutComponent(java.awt.BorderLayout.CENTER);
                assertEquals("export", query.getText());
                query.postActionEvent();
                assertEquals(11, editor.getSelectionStart());
                query.postActionEvent();
                assertEquals(0, editor.getSelectionStart());
                assertFalse(panel.dirty());
                editor.append("!");
                assertTrue(save.isEnabled());
                editor.setText(content.text());
                assertFalse(save.isEnabled());
            }
        });
    }

    @Test void deactivationWaitsForEventThreadBeforeReturning() throws Exception {
        HostExtensions host = proxy(HostExtensions.class, (method, args) -> com.jlshell.plugin.api.lifecycle.Registration.noop());
        ProgramPluginContext context = proxy(ProgramPluginContext.class, (method, args) -> host);
        var plugin = new FilePreviewPlugin(); plugin.activate(context);
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            blocked.countDown();
            try { release.await(); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
        });
        assertTrue(blocked.await(2, TimeUnit.SECONDS));
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var stopped = workers.submit(plugin::deactivate);
            try { assertThrows(TimeoutException.class, () -> stopped.get(150, TimeUnit.MILLISECONDS)); }
            finally { release.countDown(); }
            stopped.get(2, TimeUnit.SECONDS);
        } finally { release.countDown(); }
    }

    private static org.fife.ui.rsyntaxtextarea.RSyntaxTextArea findEditor(java.awt.Component component) {
        if (component instanceof org.fife.ui.rsyntaxtextarea.RSyntaxTextArea area) return area;
        if (component instanceof java.awt.Container container) for (var child : container.getComponents()) {
            var result = findEditor(child); if (result != null) return result;
        }
        return null;
    }
    private HostExtensions.FileRef ref(Path file) { return new HostExtensions.FileRef(null, file.toString(), file.getFileName().toString(), false, 0); }
    private interface Handler { Object call(String method, Object[] args) throws Exception; }
    private static <T> T proxy(Class<T> type, Handler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (object, method, args) -> handler.call(method.getName(), args)));
    }
}
