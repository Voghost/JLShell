package com.jlshell.preview;

import com.jlshell.plugin.api.*;
import com.jlshell.plugin.api.host.HostExtensions;
import com.jlshell.plugin.api.lifecycle.Registration;
import com.jlshell.plugin.api.ui.*;
import com.jlshell.program.api.*;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.concurrent.*;
import javax.swing.*;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PagedTextViewTest {
    @TempDir Path temporary;
    private final FilePreviewPlugin plugin = new FilePreviewPlugin();
    private HostExtensions.PreviewProvider provider;
    private JComponent pane;

    @BeforeEach void activate() {
        var host = (HostExtensions) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HostExtensions.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("registerPreview")) provider = (HostExtensions.PreviewProvider) arguments[0];
                    return Registration.noop();
                });
        plugin.activate((ProgramPluginContext) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ProgramPluginContext.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "host" -> host;
                    case "fonts" -> PluginFonts.unavailable();
                    case "themeNameProperty" -> ObservableValue.constant("Light");
                    default -> null;
                }));
    }

    @AfterEach void close() throws Exception {
        plugin.deactivate();
    }

    private void open(Path path) throws Exception {
        var ref = new HostExtensions.FileRef(null, path.toString(), path.getFileName().toString(), false, Files.size(path));
        assertTrue(provider.accepts().test(ref));
        pane = provider.create().apply(ref).get(10, TimeUnit.SECONDS);
    }

    private void tick() throws Exception {
        SwingUtilities.invokeAndWait(() -> find(pane, PagedTextView.class, "preview.paged").poll());
    }

    private static <T> T find(Component component, Class<T> type, String name) {
        if (type.isInstance(component) && (name == null || name.equals(component.getName()))) return type.cast(component);
        if (component instanceof Container parent) for (var child : parent.getComponents()) {
            var result = find(child, type, name);
            if (result != null) return result;
        }
        return null;
    }

    private RSyntaxTextArea editor() { return find(pane, RSyntaxTextArea.class, null); }
    private AbstractButton button(String name) { return find(pane, AbstractButton.class, "preview." + name); }
    private void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            var check = new FutureTask<>(condition);
            SwingUtilities.invokeAndWait(check);
            if (check.get()) return;
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        var range = new FutureTask<>(() -> find(pane, JLabel.class, "preview.range"));
        SwingUtilities.invokeAndWait(range);
        fail("Timed out, status: " + range.get());
    }

    @Test void editorJumpsReplacesLiterallyAndUndoesAsOneOperation() throws Exception {
        String original = "foo\nFoo\nz";
        Path path = Files.writeString(temporary.resolve("sysdetect.py"), original);
        open(path);
        SwingUtilities.invokeAndWait(() -> {
            button("position").doClick(0);
            var jump = find(pane, JTextField.class, "preview.jump");
            jump.setText("999:2");
            jump.postActionEvent();
            assertEquals(0, editor().getCaretPosition());
            jump.setText("2:3");
            jump.postActionEvent();
            assertEquals(6, editor().getCaretPosition());
            editor().select(0, 3);
            editor().getActionForKeyStroke(KeyStroke.getKeyStroke("ctrl H")).actionPerformed(null);
            var value = find(pane, JTextField.class, "preview.replacement");
            assertTrue(value.getParent().isVisible());
            value.setText("$1");
            button("replaceAll").doClick(0);
            assertEquals("$1\n$1\nz", editor().getText());
            editor().undoLastAction();
            assertEquals(original, editor().getText());
            editor().select(0, 3);
            button("replace").doClick(0);
            assertEquals("$1\nFoo\nz", editor().getText());
            assertEquals("Foo", editor().getSelectedText());
        });
        assertEquals(original, Files.readString(path));
    }

    @Test void manualEncodingUsesOriginalBytesAndSurvivesSwitchingToFollow() throws Exception {
        var charset = java.nio.charset.Charset.forName("Big5");
        String text = "中文";
        var path = Files.write(temporary.resolve("short.txt"), text.getBytes(charset));
        open(path);
        SwingUtilities.invokeAndWait(() -> {
            var menu = find(pane, JComboBox.class, "preview.encoding");
            assertEquals("自动识别", menu.getItemAt(0));
            menu.setSelectedItem("Big5");
        });
        await(() -> editor().isEditable() && editor().getText().equals(text));
        SwingUtilities.invokeAndWait(() -> button("follow").doClick(0));
        await(() -> !editor().isEditable() && editor().getText().equals(text));
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("Big5", find(pane, JComboBox.class, "preview.encoding").getSelectedItem());
            button("edit").doClick(0);
        });
        await(() -> editor().isEditable() && editor().getText().equals(text));
    }

    @Test void followsPlainTextAsLogAndReturnsToEditor() throws Exception {
        open(Files.writeString(temporary.resolve("service.txt"), "[INFO] start\n"));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(editor().isEditable());
            button("follow").doClick(0);
        });
        await(() -> editor().getText().contains("start"));
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(PreviewTokens.LOG, editor().getSyntaxEditingStyle());
            assertFalse(editor().isEditable());
            button("edit").doClick(0);
        });
        await(() -> editor().isEditable());
    }

    @Test void denseTextBelowOneMiBDoesNotExposePartialSaving() throws Exception {
        var path = Files.writeString(temporary.resolve("items.txt"), "item\n".repeat(20001));
        open(path);
        await(() -> editor().getDocument().getLength() > 0);
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(editor().isEditable());
            assertTrue(editor().getLineCount() <= 4097);
            button("edit").doClick(0);
        });
        await(() -> find(pane, JLabel.class, "preview.range").getText().contains("20,000"));
        SwingUtilities.invokeAndWait(() -> assertFalse(editor().isEditable()));
        assertEquals("item\n".repeat(20001), Files.readString(path));
    }

    @Test void aboveLimitExplainsFailureAndStopsFollowing() throws Exception {
        var path = temporary.resolve("too-large.log");
        try (var out = new java.io.RandomAccessFile(path.toFile(), "rw")) {
            out.setLength(LargeTextSource.LIMIT + 1);
        }
        open(path);
        await(() -> find(pane, JLabel.class, "preview.range").getText().contains("100 MiB"));
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(button("follow").isSelected());
            assertTrue(editor().getText().isEmpty());
            assertFalse(button("edit").isVisible());
        });
    }

    @Test void followsAppendAndRotationPausesForSelectionAndSwitchesToEditing() throws Exception {
        Path log = Files.writeString(temporary.resolve("gateway.log"), "INFO started\n");
        open(log);
        await(() -> editor().getText().contains("started"));
        Files.writeString(log, "WARN 连接超时\n", StandardOpenOption.APPEND);
        tick();
        await(() -> editor().getText().endsWith("连接超时\n"));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(button("follow").isSelected());
            editor().select(0, 4);
            assertFalse(button("follow").isSelected());
            assertFalse(editor().isEditable());
            button("follow").doClick(0);
        });
        await(() -> editor().getSelectionStart() == editor().getDocument().getLength());
        Files.writeString(log, "DEBUG new\n");
        tick();
        await(() -> editor().getText().equals("DEBUG new\n"));
        SwingUtilities.invokeAndWait(() -> button("edit").doClick(0));
        await(() -> editor().isEditable() && editor().getText().equals("DEBUG new\n"));
        SwingUtilities.invokeAndWait(() -> button("follow").doClick(0));
        await(() -> !editor().isEditable() && button("follow").isSelected() && editor().getText().contains("new"));
    }

    @Test void navigatesAndSearchesHundredMiBWithoutAddingWholeFileToDocument() throws Exception {
        Path log = temporary.resolve("trace.log");
        var chunk = ("INFO " + "x".repeat(122) + "\n").repeat(512).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (var output = Files.newOutputStream(log)) {
            output.write("first entry\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            for (int n = 1; n < LargeTextSource.LIMIT / chunk.length; n++) output.write(chunk);
            output.write(chunk, 0, chunk.length - 12 - 16);
            output.write("ERROR at edge!!\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        assertEquals(LargeTextSource.LIMIT, Files.size(log));
        open(log);
        await(() -> editor().getText().contains("at edge"));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(button("follow").isSelected());
            assertFalse(button("edit").isVisible());
            assertTrue(editor().getDocument().getLength() < 140000);
            button("first").doClick(0);
        });
        await(() -> editor().getText().startsWith("first entry"));
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(button("follow").isSelected());
            button("find").doClick(0);
            var query = find(pane, JTextField.class, "preview.query");
            query.setText("error at EDGE");
            query.postActionEvent();
        });
        await(() -> "ERROR at edge".equals(editor().getSelectedText()));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(editor().getDocument().getLength() < 140000);
            find(pane, JTextField.class, "preview.query").setText("first entry");
            button("search.previous").doClick(0);
        });
        await(() -> "first entry".equals(editor().getSelectedText()));
    }
}
