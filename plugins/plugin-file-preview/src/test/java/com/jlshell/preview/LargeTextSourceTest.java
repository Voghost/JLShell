package com.jlshell.preview;

import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.host.HostExtensions.FileRef;
import com.jlshell.program.api.ProgramFileService;
import com.jlshell.program.api.ProgramWorkspaceService;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

class LargeTextSourceTest {
    @TempDir Path directory;

    private LargeTextSource source(byte[] data) throws Exception {
        Path file = Files.write(directory.resolve("server.log"), data);
        return new LargeTextSource(new FileRef(null, file.toString(), "server.log", false, data.length), null);
    }

    @Test void visitsEveryByteBothWaysWithNoSplitCharacterOrMissingLine() throws Exception {
        for (var cs : List.of(UTF_8, UTF_16BE, UTF_16LE, Charset.forName("GB18030"))) {
            String raw = "启动 🐈 INFO (服务)\r\n".repeat(13000) + "最后";
            String value = (cs.equals(UTF_8) || cs.equals(UTF_16BE) || cs.equals(UTF_16LE) ? "\ufeff" : "") + raw;
            var source = source(value.getBytes(cs));
            var stamp = source.stat();
            var result = new StringBuilder();
            long offset = 0;
            while (offset < stamp.size()) {
                var page = source.page(stamp, offset, null);
                assertEquals(cs, page.charset());
                assertEquals(offset, page.start());
                assertTrue(page.end() > page.start());
                assertEquals(page.end(), page.offset(page.text().length()));
                assertEquals(page.text().length(), page.index(page.end()));
                assertTrue(page.text().lines().count() <= 4096);
                result.append(page.text());
                offset = page.end();
            }
            assertTrue(raw.replace("\r\n", "\n").contentEquals(result));
            while (offset > 0) {
                var page = source.page(stamp, offset - 1, cs);
                assertEquals(offset, page.end());
                offset = page.start();
            }
            var hit = source.search(stamp, cs, "iNFo", stamp.size(), false);
            var page = source.page(stamp, hit, cs);
            assertEquals("INFO", page.text().substring(page.index(hit.offset()), page.index(hit.offset() + hit.length())));
            assertEquals(hit.offset(), page.offset(page.index(hit.offset())));
        }
    }

    @Test void alignsLongGb18030LinesEvenWithNoNearbyWhitespace() throws Exception {
        String text = "x" + "🥟".repeat(280000) + "末尾";
        Charset cs = Charset.forName("GB18030");
        var source = source(text.getBytes(cs));
        var stamp = source.stat();
        var last = source.page(stamp, -1, cs);
        assertTrue(last.text().endsWith("末尾"));
        var result = new StringBuilder();
        for (long offset = 0; offset < stamp.size();) {
            var page = source.page(stamp, offset, cs);
            assertEquals(offset, page.start());
            result.append(page.text());
            offset = page.end();
        }
        assertTrue(text.contentEquals(result));
        assertEquals(stamp.size() - 4, source.search(stamp, cs, "末尾", 0, true).offset());
    }

    @Test void literalSearchSpansChunkAndPageEdgesInBothDirections() throws Exception {
        String keyword = "[ERROR] 中文";
        String text = "a".repeat(1024 * 1024 - 3) + keyword + "x".repeat(1024 * 1024 - 4);
        var source = source(text.getBytes(UTF_8));
        var stamp = source.stat();
        var hit = source.search(stamp, null, "[error] 中文", 0, true);
        assertEquals(1024 * 1024 - 3, hit.offset());
        assertEquals(hit, source.search(stamp, UTF_8, keyword, stamp.size(), false));
        assertEquals(hit, source.search(stamp, UTF_8, keyword, hit.offset(), false));
        assertNull(source.search(stamp, UTF_8, keyword, hit.offset() - 1, false));
        assertNull(source.search(stamp, UTF_8, keyword, hit.offset() + 1, true));
        assertEquals(hit, source.searchWrapped(stamp, UTF_8, keyword, hit.offset() + 1, true));
        assertEquals(hit, source.searchWrapped(stamp, UTF_8, keyword, hit.offset() - 1, false));
        var page = source.page(stamp, hit, UTF_8);
        assertEquals(keyword, page.text().substring(page.index(hit.offset()), page.index(hit.offset() + hit.length())));
    }

    @Test void updatesPartialUtf8AndHandlesRotation() throws Exception {
        byte[] bytes = "测试 123 中".getBytes(UTF_8);
        var source = source(Arrays.copyOf(bytes, bytes.length - 1));
        var page = source.tail(source.stat(), null, null);
        assertEquals("测试 123 ", page.text());
        source(bytes);
        page = source.tail(source.stat(), page, null);
        assertEquals("测试 123 中", page.text());
        assertTrue(source.tailMatches(page));
        source("测试 123 文".getBytes(UTF_8));
        assertFalse(source.tailMatches(page));
        source("INFO replacement".getBytes(UTF_8));
        page = source.tail(source.stat(), page, null);
        assertEquals("INFO replacement", page.text());
        source(new byte[0]);
        assertEquals("", source.tail(source.stat(), page, null).text());
    }

    @Test void followingAcrossGridBoundariesPreservesManualPageNavigation() throws Exception {
        var source = source(("x".repeat(65530) + "日志\r\n").getBytes(UTF_8));
        var current = source.tail(source.stat(), null, UTF_8);
        for (String data : List.of("more\n".repeat(900), "x\r".repeat(9000), "每次追加\r\n".repeat(4000))) {
            Files.writeString(directory.resolve("server.log"), data, java.nio.file.StandardOpenOption.APPEND);
            current = source.tail(source.stat(), current, UTF_8);
            var last = source.page(current.stamp(), -1, UTF_8);
            assertEquals(last.start(), current.start());
            assertEquals(last.text(), current.text());
            assertTrue(last.text().lines().count() <= 4096);
            assertEquals(current.start(), source.page(current.stamp(), current.start() - 1, UTF_8).end());
        }
    }

    @Test void rejectsBinaryAndHonoursCancellation() throws Exception {
        var source = source(new byte[]{1, 0, 3});
        var stamp = source.stat();
        assertThrows(IOException.class, () -> source.page(stamp, 0L, null));
        Thread.currentThread().interrupt();
        try { assertThrows(InterruptedException.class, () -> source.search(stamp, UTF_8, "error", 0, true)); }
        finally { Thread.interrupted(); }
    }

    @Test void hundredMiBSftpUsesBoundedReadsAndOnlyFetchesNewBytesDuringFollow() throws Exception {
        var size = new AtomicLong(LargeTextSource.LIMIT - 5);
        var requested = new AtomicLong();
        var calls = new AtomicInteger();
        var files = proxy(ProgramFileService.class, (method, args) -> switch (method) {
            case "stat" -> CompletableFuture.completedFuture(
                    new ProgramFileService.File("app.log", "/app.log", size.get(), false, "", null));
            case "readRange" -> {
                long offset = (Long)args[1];
                int count = (Integer)args[2];
                assertTrue(count <= 4 * 1024 * 1024);
                assertTrue(offset + count <= size.get());
                requested.addAndGet(count);
                calls.incrementAndGet();
                byte[] data = new byte[count];
                Arrays.fill(data, (byte)'a');
                if (offset + count == LargeTextSource.LIMIT)
                    System.arraycopy("ERROR".getBytes(UTF_8), 0, data, count - 5, 5);
                yield CompletableFuture.completedFuture(data);
            }
            default -> throw new AssertionError(method);
        });
        var workspace = proxy(ProgramWorkspaceService.class, (m, args) -> files);
        var context = proxy(ProgramPluginContext.class, (m, args) -> workspace);
        var source = new LargeTextSource(new FileRef("ssh", "/app.log", "app.log", false, 0), context);
        var page = source.tail(source.stat(), null, null);
        assertTrue(requested.getAndSet(0) < 256 * 1024);
        size.addAndGet(5);
        page = source.tail(source.stat(), page, null);
        assertTrue(page.text().endsWith("ERROR"));
        assertEquals(261, requested.get());
        calls.set(0);
        assertEquals(size.get() - 5, source.search(source.stat(), UTF_8, "error", 0, true).offset());
        assertTrue(calls.get() <= 101);
        requested.set(0);
        assertNull(source.searchWrapped(source.stat(), UTF_8, "missing", size.get() / 3, false));
        assertTrue(requested.get() < size.get() + 1024 * 1024);
        size.incrementAndGet();
        assertThrows(IOException.class, source::stat);
    }

    private static <T> T proxy(Class<T> type, BiFunction<String, Object[], Object> invoke) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (p, method, args) -> invoke.apply(method.getName(), args)));
    }
}
