package com.jlshell.preview;

import com.jlshell.plugin.api.host.HostExtensions.FileRef;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

class TextEncodingTest {
    @TempDir Path dir;

    @Test void detectsDeclaredCharsetsWithInvalidDeclarationFallback() throws Exception {
        for (var entry : List.of(
                List.of("GBK", "#!/usr/bin/python\n# -*- coding: gbk -*-\n# 中文配置"),
                List.of("Big5", "<meta charset=\"big5\">繁體中文"),
                List.of("Shift_JIS", "<?xml version='1.0' encoding='Shift_JIS'?>日本語"),
                List.of("windows-1252", "@charset \"windows-1252\"; Café €"),
                List.of("UTF-8", "# coding: nope\n# 这是中文"),
                List.of("UTF-8", "# coding: utf_8\n# 文件格式"),
                List.of("GB18030", "# coding: utf-8\n# 中文配置"))) {
            var cs = Charset.forName(entry.getFirst());
            byte[] data = entry.getLast().getBytes(cs);
            var decoded = TextContent.decode(data, null);
            assertEquals(cs, decoded.charset(), entry.getLast());
            assertArrayEquals(data, decoded.encode(decoded.text()));
            assertEquals(entry.getLast(), decoded.text());
        }
    }

    @Test void detectsTraditionalChineseAndJapaneseAndWindowsText() throws Exception {
        for (var entry : List.of(
                List.of("Big5", "繁體中文測試，此為臺灣地區，文字編碼實驗。"),
                List.of("Shift_JIS", "これは日本語のテキストです。"),
                List.of("windows-1252", "¡Hola! Décembre €"))) {
            var cs = Charset.forName(entry.getFirst());
            String text = entry.getLast().repeat(50);
            assertEquals(text, TextContent.decode(text.getBytes(cs), null).text());
        }
    }

    @Test void unicodeWithAndWithoutBomRoundTripsAndRejectsConflictingSelections() throws Exception {
        for (var cs : List.of(UTF_8, UTF_16LE, UTF_16BE, Charset.forName("UTF-32LE"), Charset.forName("UTF-32BE"))) {
            String text = "#!/usr/bin/env python\r\n# 配置中文 🐟\n";
            for (var prefix : List.of("", "\ufeff")) {
                byte[] bytes = (prefix + text).getBytes(cs);
                var decoded = TextContent.decode(bytes, null);
                assertEquals(cs, decoded.charset());
                assertEquals(text.replace("\r\n", "\n"), decoded.text());
                assertArrayEquals(bytes, decoded.encode(decoded.text()));
                if (!prefix.isEmpty()) {
                    assertThrows(IOException.class, () -> TextContent.decode(bytes, ISO_8859_1));
                }
            }
        }
        assertThrows(IOException.class, () -> TextContent.decode(new byte[1000], null));
    }

    @Test void oldWindowsRuntimeUsesItsNativeCodePagesOnlyWhenTheExactCodecIsMissing() {
        Charset cp950 = Charset.forName("x-windows-950");
        Charset cp949 = Charset.forName("x-windows-949");
        Charset gbk = Charset.forName("GBK");
        var subset = List.of(cp950, cp949, gbk);
        assertEquals(cp950, TextEncoding.known("Big5", subset));
        assertEquals(cp949, TextEncoding.known("EUC-KR", subset));
        assertEquals(gbk, TextEncoding.known("GB2312", subset));
        assertNull(TextEncoding.known("EUC-JP", subset));
        assertEquals("Big5", TextEncoding.known("Big5", List.of(cp950, Charset.forName("Big5"))).name());
        assertTrue(TextEncoding.multibyte(cp949));
        assertTrue(TextEncoding.multibyte(cp950));
    }

    @Test void manuallySelectedMultibyteCharsetsPageAndSearchAtRealByteOffsets() throws Exception {
        for (var entry : List.of(
                List.of("GBK", "中文丂丄"),
                List.of("GB2312", "中文服务"),
                List.of("Big5", "一丁繁體"),
                List.of("x-windows-950", "一丁繁體"),
                List.of("x-windows-949", "한국어"),
                List.of("Shift_JIS", "あいうえおｶﾀｶﾅ"),
                List.of("windows-31j", "あいうえおｶﾀｶﾅ"),
                List.of("EUC-JP", "あいうえおｶﾀｶﾅ丂"),
                List.of("EUC-KR", "한국어"),
                List.of("UTF-32BE", "中文🪟"),
                List.of("UTF-32LE", "中文🪟"))) {
            Charset cs = Charset.forName(entry.getFirst());
            String prefix = "X" + entry.getLast().repeat(42000);
            String text = prefix + "END\r\n" + entry.getLast();
            byte[] data = text.getBytes(cs);
            var file = Files.write(dir.resolve("sample.txt"), data);
            var source = new LargeTextSource(new FileRef(null, file.toString(), "sample.txt", false, data.length), null);
            var stamp = source.stat();
            StringBuilder joined = new StringBuilder();
            for (long offset = 0; offset < stamp.size();) {
                var page = source.page(stamp, offset, cs);
                assertEquals(offset, page.start(), cs.name());
                assertEquals(page.end(), page.offset(page.text().length()), cs.name());
                assertTrue(page.start() < page.end());
                joined.append(page.text());
                offset = page.end();
            }
            assertTrue(text.replace("\r\n", "\n").contentEquals(joined), cs.name());
            var match = source.search(stamp, cs, "end", stamp.size(), false);
            assertEquals(prefix.getBytes(cs).length, match.offset(), cs.name());
            assertEquals(match, source.search(stamp, cs, "END", 1, true), cs.name());
            var page = source.page(stamp, match, cs);
            assertEquals("END", page.text().substring(page.index(match.offset()), page.index(match.offset() + match.length())));
        }
    }
}
