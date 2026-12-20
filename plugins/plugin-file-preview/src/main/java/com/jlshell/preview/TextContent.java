package com.jlshell.preview;

import java.io.IOException;
import java.nio.*;
import java.nio.charset.*;
import java.util.Arrays;

record TextContent(String text, Charset charset, byte[] bom, String newline, java.util.List<String> endings) {
    static TextContent decode(byte[] bytes, Charset selected) throws IOException {
        Charset charset = selected;
        int offset = 0;
        if (starts(bytes, 0xef, 0xbb, 0xbf)) { charset = StandardCharsets.UTF_8; offset = 3; }
        else if (starts(bytes, 0xff, 0xfe)) { charset = StandardCharsets.UTF_16LE; offset = 2; }
        else if (starts(bytes, 0xfe, 0xff)) { charset = StandardCharsets.UTF_16BE; offset = 2; }
        if (charset == null) {
            try { return decode(bytes, StandardCharsets.UTF_8); }
            catch (CharacterCodingException invalidUtf8) {
                try { return decode(bytes, Charset.forName("GB18030")); }
                catch (CharacterCodingException invalidGb18030) { return decode(bytes, StandardCharsets.ISO_8859_1); }
            }
        }
        String raw = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
        long controls = raw.chars().filter(c -> c == 0 || c < 32 && c != '\n' && c != '\r' && c != '\t' && c != '\f').count();
        if (raw.indexOf('\0') >= 0 || controls > Math.max(2, raw.length() / 100)) throw new IOException("检测到二进制内容，无法作为文本编辑");
        String newline = raw.contains("\r\n") ? "\r\n" : raw.contains("\r") ? "\r" : "\n";
        var endings = new java.util.ArrayList<String>();
        var matcher = java.util.regex.Pattern.compile("\\r\\n|\\r|\\n").matcher(raw);
        while (matcher.find()) {
            if (endings.size() >= 19_999) throw new FileStore.EditLimit();
            endings.add(matcher.group());
        }
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        validate(normalized);
        return new TextContent(normalized, charset, Arrays.copyOf(bytes, offset), newline, java.util.List.copyOf(endings));
    }
    byte[] encode(String edited) throws IOException {
        validate(edited);
        String[] lines = edited.split("\n", -1);
        String[] separators = new String[lines.length - 1];
        Arrays.fill(separators, newline);
        int oldLine = 0, newLine = 0;
        for (var change : TextDiff.compare(text, edited)) {
            while (oldLine < change.oldStart()) copyEnding(separators, newLine++, oldLine++);
            for (int i = 0; i < Math.min(change.oldCount(), change.newCount()); i++) {
                copyEnding(separators, change.newStart() + i, change.oldStart() + i);
            }
            oldLine = change.oldStart() + change.oldCount();
            newLine = change.newStart() + change.newCount();
        }
        while (newLine < separators.length) copyEnding(separators, newLine++, oldLine++);
        var raw = new StringBuilder(edited.length());
        for (int i = 0; i < lines.length; i++) {
            raw.append(lines[i]);
            if (i < separators.length) raw.append(separators[i]);
        }
        var data = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(raw));
        byte[] result = new byte[bom.length + data.remaining()];
        System.arraycopy(bom, 0, result, 0, bom.length);
        data.get(result, bom.length, data.remaining());
        FileStore.checkSize(result, FileStore.TEXT_LIMIT);
        return result;
    }
    private void copyEnding(String[] target, int newLine, int oldLine) {
        if (newLine < target.length && oldLine < endings.size()) target[newLine] = endings.get(oldLine);
    }
    static void validate(String text) throws IOException {
        if (text.length() > FileStore.TEXT_LIMIT || text.chars().filter(c -> c == '\n').count() >= 20000) {
            throw new FileStore.EditLimit();
        }
    }
    private static boolean starts(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if ((bytes[i] & 255) != prefix[i]) return false;
        return true;
    }
}
