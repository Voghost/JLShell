package com.jlshell.preview;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import javax.swing.JComboBox;
import org.mozilla.universalchardet.UniversalDetector;

import static java.nio.charset.StandardCharsets.*;

/** Only stateless encodings whose byte offsets can be mapped by LargeTextSource. */
final class TextEncoding {
    private static final List<Charset> AVAILABLE = Arrays.stream(new String[]{
            "UTF-8", "GB18030", "GBK", "GB2312", "Big5", "x-windows-950", "UTF-16LE", "UTF-16BE", "UTF-32LE", "UTF-32BE",
            "windows-1252", "windows-1251", "windows-1250", "ISO-8859-1", "ISO-8859-2", "KOI8-R",
            "Shift_JIS", "windows-31j", "EUC-JP", "EUC-KR", "x-windows-949"
    }).filter(Charset::isSupported).map(Charset::forName).distinct().toList();
    private static final Pattern DECLARATION = Pattern.compile(
            "(?im)(?:^[ \\t]*#[^\\r\\n]{0,120}?coding\\s*[:=]|<\\?xml[^>]{0,180}?encoding\\s*=|"
            + "<meta\\b[^>]{0,250}?charset\\s*=|@charset\\s+)\\s*['\\\"]?([a-zA-Z0-9_.-]{1,40})");

    private TextEncoding() {}

    static JComboBox<String> selector() {
        var menu = new JComboBox<String>();
        menu.setName("preview.encoding");
        menu.addItem("自动识别");
        for (var cs : AVAILABLE) menu.addItem(cs.name());
        menu.setMaximumRowCount(12);
        menu.getAccessibleContext().setAccessibleName("文件编码");
        menu.putClientProperty("JComponent.sizeVariant", "small");
        menu.putClientProperty("jlshell.ideaForm", false);
        return menu;
    }

    static Charset selection(JComboBox<String> menu) {
        return menu.getSelectedIndex() <= 0 ? null : Charset.forName((String) menu.getSelectedItem());
    }

    private static Charset known(String name) { return known(name, AVAILABLE); }

    static Charset known(String name, List<Charset> available) {
        if (name == null) return null;
        for (var cs : available) {
            if (cs.name().equalsIgnoreCase(name) || cs.aliases().stream().anyMatch(name::equalsIgnoreCase)) return cs;
        }
        // Older Windows images ship CP950/949 in java.base without jdk.charsets.
        // Always prefer the declared codec when both are available.
        String compatible = switch (name.toUpperCase(java.util.Locale.ROOT)) {
            case "BIG5", "BIG-5", "CP950" -> "x-windows-950";
            case "EUC-KR", "EUC_KR", "CP949" -> "x-windows-949";
            case "GB2312", "GB_2312-80", "CP936" -> "GBK";
            case "CP932" -> "windows-31j";
            default -> "";
        };
        return available.stream().filter(cs -> cs.name().equals(compatible)).findFirst().orElse(null);
    }

    static Charset bom(byte[] data) {
        if (data.length < 2) return null;
        int a = data[0] & 255, b = data[1] & 255;
        if (data.length >= 4) {
            if (a == 255 && b == 254 && data[2] == 0 && data[3] == 0) return known("UTF-32LE");
            if (a == 0 && b == 0 && data[2] == -2 && data[3] == -1) return known("UTF-32BE");
        }
        if (a == 255 && b == 254) return UTF_16LE;
        if (a == 254 && b == 255) return UTF_16BE;
        if (a == 239 && b == 187 && data.length >= 3 && data[2] == (byte) 191) return UTF_8;
        return null;
    }

    static int bomLength(byte[] data, Charset charset) {
        if (!charset.equals(bom(data))) return 0;
        return charset.equals(UTF_8) ? 3 : stride(charset);
    }

    static int stride(Charset cs) {
        if (cs.equals(UTF_16LE) || cs.equals(UTF_16BE)) return 2;
        return cs.name().startsWith("UTF-32") ? 4 : 1;
    }

    // Respect explicit reloads. A BOM belongs to the file and cannot be silently
    // reinterpreted or lost on save.
    static Charset resolve(byte[] data, Charset selected, boolean partial) throws IOException {
        var mark = bom(data);
        if (mark != null) {
            if (selected != null && !selected.equals(mark)) throw new IOException("文件带有 " + mark.name() + " 字节序标记");
            return mark;
        }
        if (selected != null) return selected;
        var wide = withoutBom(data);
        if (wide != null && valid(data, wide, partial)) return wide;

        var header = new String(data, 0, Math.min(data.length, 4096), ISO_8859_1);
        var match = DECLARATION.matcher(header);
        if (match.find()) {
            var declared = known(match.group(1));
            if (declared != null && stride(declared) == 1 && valid(data, declared, partial)) return declared;
        }
        if (valid(data, UTF_8, partial)) return UTF_8;

        var detector = new UniversalDetector();
        detector.handleData(data, 0, Math.min(data.length, 64 * 1024));
        detector.dataEnd();
        var guess = known(detector.getDetectedCharset());
        // Short GBK comments are often guessed as single-byte Cyrillic or Western
        // text. Prefer a valid multibyte reading in that ambiguous case.
        var gb = known("GB18030");
        if (guess != null && multibyte(guess) && valid(data, guess, partial)) return guess;
        if (gb != null && valid(data, gb, partial)) return gb;
        if (guess != null && stride(guess) == 1 && valid(data, guess, partial)) return guess;
        var western = known("windows-1252");
        return western != null && valid(data, western, partial) ? western : ISO_8859_1;
    }

    static boolean multibyte(Charset cs) {
        return switch (cs.name()) {
            case "GB18030", "GBK", "GB2312", "Big5", "x-windows-950",
                    "Shift_JIS", "windows-31j", "EUC-JP", "EUC-KR", "x-windows-949" -> true;
            default -> false;
        };
    }

    private static boolean valid(byte[] data, Charset cs, boolean partial) {
        var bytes = ByteBuffer.wrap(data);
        var chars = CharBuffer.allocate(4096);
        var decoder = cs.newDecoder();
        while (true) {
            var result = decoder.decode(bytes, chars.clear(), !partial);
            if (!result.isOverflow()) return !result.isError();
        }
    }

    // A high density of zero bytes alone is not evidence of text. Require an
    // aligned run of printable code units, and leave binary rejection in place.
    private static Charset withoutBom(byte[] data) {
        int n = Math.min(data.length, 4096);
        if (n < 4) return null;
        int le16 = 0, be16 = 0, le32 = 0, be32 = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            if (data[i + 1] == 0 && printable(data[i])) le16++;
            if (data[i] == 0 && printable(data[i + 1])) be16++;
            if (i % 4 == 0 && i + 3 < n) {
                if (data[i + 3] == 0 && data[i + 2] == 0 && (data[i + 1] != 0 || printable(data[i]))) le32++;
                if (data[i] == 0 && data[i + 1] == 0 && (data[i + 2] != 0 || printable(data[i + 3]))) be32++;
            }
        }
        int minimum32 = Math.max(2, n / 4 * 3 / 4);
        if (le32 >= minimum32 && be32 == 0) return known("UTF-32LE");
        if (be32 >= minimum32 && le32 == 0) return known("UTF-32BE");
        int minimum16 = Math.max(2, n / 2 / 8);
        if (le16 >= minimum16 && le16 > 4 * be16) return UTF_16LE;
        if (be16 >= minimum16 && be16 > 4 * le16) return UTF_16BE;
        return null;
    }

    private static boolean printable(byte ch) {
        return ch >= 32 && ch < 127 || ch == '\t' || ch == '\r' || ch == '\n';
    }
}
