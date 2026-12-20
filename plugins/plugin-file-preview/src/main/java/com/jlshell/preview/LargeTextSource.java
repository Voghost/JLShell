package com.jlshell.preview;

import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.host.HostExtensions.FileRef;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static java.nio.charset.StandardCharsets.*;

/** Worker-only bounded range reads. All positions outside a Page are absolute byte offsets. */
final class LargeTextSource {
    static final long LIMIT = 100L * 1024 * 1024;
    private static final int PAGE = 64 * 1024, SLOP = 4096, MAX_LINES = 4096;
    private static final int SEARCH_BLOCK = 1024 * 1024;
    private static final Charset GB = Charset.forName("GB18030");
    private final FileRef file;
    private final ProgramPluginContext context;
    private Stamp gbStamp;
    private final int[] gbStarts = new int[(int) (LIMIT / PAGE) + 1];

    record Stamp(long size, String version) {}
    record Hit(long offset, int length) {}

    /** A byte offset for each Swing UTF-16 position, including folded CRLF and stripped BOM. */
    record Page(Stamp stamp, long start, long end, String text, Charset charset, byte[] raw, int[] positions) {
        int index(long byteOffset) {
            int target = (int) Math.clamp(byteOffset, start, end) - (int) start;
            int found = Arrays.binarySearch(positions, target);
            if (found < 0) return Math.max(0, -found - 2);
            while (found > 0 && positions[found - 1] == target) found--;
            return found;
        }
        long offset(int charIndex) { return start + positions[Math.clamp(charIndex, 0, text.length())]; }
    }

    LargeTextSource(FileRef file, ProgramPluginContext context) {
        this.file = file;
        this.context = context;
    }

    Stamp stat() throws Exception {
        checkInterrupted();
        Stamp stamp;
        if (file.remote()) {
            var info = await(context.workspace().files(file.sessionId()).stat(file.path()));
            if (info.directory()) throw new IOException("请选择普通文件");
            stamp = new Stamp(info.size(), Objects.toString(info.lastModified(), ""));
        } else {
            var info = Files.readAttributes(Path.of(file.path()), BasicFileAttributes.class);
            if (!info.isRegularFile()) throw new IOException("请选择普通文件");
            stamp = new Stamp(info.size(), info.fileKey() + "@" + info.lastModifiedTime());
        }
        checkLimit(stamp);
        return stamp;
    }

    private static void checkLimit(Stamp stamp) throws IOException {
        if (stamp.size() < 0 || stamp.size() > LIMIT) throw new IOException("文本预览最多支持 100 MiB");
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        try { return future.get(30, TimeUnit.SECONDS); }
        catch (TimeoutException | InterruptedException e) { future.cancel(true); throw e; }
    }

    private byte[] read(long start, long end) throws Exception {
        checkInterrupted();
        int count = Math.toIntExact(end - start);
        if (start < 0 || count < 0 || end > LIMIT || count > 4 * 1024 * 1024)
            throw new IOException("文件读取范围无效");
        if (count == 0) return new byte[0];
        if (file.remote()) {
            var data = await(context.workspace().files(file.sessionId()).readRange(file.path(), start, count));
            if (data.length != count) throw changed();
            return data;
        }
        try (var channel = Files.newByteChannel(Path.of(file.path()))) {
            channel.position(start);
            var buffer = ByteBuffer.allocate(count);
            while (buffer.hasRemaining()) {
                checkInterrupted();
                if (channel.read(buffer) < 0) throw changed();
            }
            return buffer.array();
        }
    }

    private static IOException changed() { return new EOFException("文件内容已变化，请重新加载"); }

    private static Charset bom(byte[] bytes) {
        if (bytes.length < 2) return null;
        int first = bytes[0] & 255, second = bytes[1] & 255;
        if (first == 255 && second == 254) return UTF_16LE;
        if (first == 254 && second == 255) return UTF_16BE;
        if (first == 239 && second == 187 && bytes.length >= 3 && bytes[2] == (byte) 191) return UTF_8;
        return null;
    }

    private static Charset detect(byte[] bytes) throws IOException {
        var mark = bom(bytes);
        if (mark != null) return mark;
        var chars = CharBuffer.allocate(bytes.length);
        for (var cs : new Charset[]{UTF_8, GB, ISO_8859_1}) {
            // A sniff or a growing log may end halfway through the last character.
            if (!cs.newDecoder().decode(ByteBuffer.wrap(bytes), chars.clear(), false).isError()) {
                checkText(chars.flip());
                return cs;
            }
        }
        throw new IOException("无法识别文本编码");
    }

    private static void checkText(CharSequence text) throws IOException {
        int controls = 0;
        int limit = Math.max(2, text.length() / 100);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 0 || c < 32 && "\t\n\r\f\u001b".indexOf(c) < 0 && ++controls > limit)
                throw new IOException("检测到二进制内容，无法作为文本预览");
        }
    }

    private static boolean wide(Charset cs) { return cs.equals(UTF_16BE) || cs.equals(UTF_16LE); }

    private static int width(byte[] data, int at, Charset cs) {
        if (wide(cs)) return 2;
        int first = data[at] & 255;
        if (first < 128) return 1;
        if (cs.equals(UTF_8)) return first >= 240 ? 4 : first >= 224 ? 3 : 2;
        if (cs.equals(GB)) return at + 1 < data.length && data[at+1] >= '0' && data[at+1] <= '9' ? 4 : 2;
        return 1;
    }

    // GB18030 can have ambiguous alignment arbitrarily far into a long line. When the
    // lookbehind has no delimiter, walk from a verified boundary and retain only offsets.
    private synchronized int gbStart(Stamp stamp, long base) throws Exception {
        if (!stamp.equals(gbStamp)) {
            gbStamp = stamp;
            Arrays.fill(gbStarts, 0);
        }
        int slot = (int) (base / PAGE);
        while (slot > 0 && (gbStarts[slot] == 0 || gbStarts[slot] > base)) slot--;
        long pos = gbStarts[slot];
        while (pos < base) {
            byte[] block = read(pos, Math.min(base, pos + SEARCH_BLOCK) + 1);
            int i = 0;
            while (i < block.length - 1) {
                i += width(block, i, GB);
                if (pos + i >= (slot + 1L) * PAGE) gbStarts[++slot] = (int) (pos + i);
            }
            pos += i;
        }
        return (int) (pos - base);
    }

    /** Advance to a character boundary. The buffer starts at an even byte offset. */
    private int align(Stamp stamp, long base, byte[] data, int at, Charset cs) throws Exception {
        if (at <= 0 || at >= data.length) return at;
        if (cs.equals(UTF_8)) {
            while (at < data.length && (data[at] & 0xc0) == 0x80) at++;
        } else if (wide(cs)) {
            at += at & 1;
            if (at + 1 < data.length) {
                int high = data[at + (cs.equals(UTF_16LE) ? 1 : 0)] & 255;
                if (high >= 0xdc && high <= 0xdf) at += 2;
            }
        } else if (cs.equals(GB)) {
            int i = at;
            // Newlines, spaces, etc. cannot be continuation bytes in GB18030.
            while (i > 0) {
                int b = data[i - 1] & 255;
                if (b < 0x30 || b > 0x39 && b <= 0x7f) break;
                i--;
            }
            if (i == 0 && base > 0) i = gbStart(stamp, base);
            while (i < at) i += width(data, i, cs);
            at = i;
        }
        return Math.min(at, data.length);
    }

    private static int unit(byte[] data, int i, Charset cs) {
        if (cs.equals(UTF_16BE)) return (data[i] & 255) << 8 | (data[i+1] & 255);
        if (cs.equals(UTF_16LE)) return (data[i+1] & 255) << 8 | (data[i] & 255);
        return data[i] & 255;
    }

    private static boolean endsLine(byte[] data, int i, Charset cs, int stride) {
        int value = unit(data, i, cs);
        return value == 10 || value == 13 && (i + stride * 2 > data.length || unit(data, i + stride, cs) != 10);
    }

    /** Each fixed byte grid line moves to the next line ending within a bounded lookahead. */
    private int boundary(Stamp stamp, long base, byte[] data, int at, Charset cs) throws Exception {
        int stride = wide(cs) ? 2 : 1;
        int stop = Math.min(at + SLOP, data.length);
        for (int i = at; i + stride <= stop; i += stride) {
            if (endsLine(data, i, cs, stride)) return i + stride;
        }
        return align(stamp, base, data, at, cs);
    }

    Page page(Stamp stamp, long offset, Charset charset) throws Exception {
        checkLimit(stamp);
        long size = stamp.size();
        long target = offset < 0 ? Math.max(0, size - 1) : Math.min(offset, Math.max(0, size - 1));
        long grid = target / PAGE * PAGE;
        long base = Math.max(0, grid - (target - grid < SLOP || size - grid < SLOP ? PAGE : 0));
        long lower = Math.max(0, base - SLOP);
        byte[] data = read(lower, Math.min(size, grid + PAGE + SLOP));
        if (charset == null) charset = detect(lower == 0 ? data : read(0, Math.min(size, SLOP * 2)));
        int start = base == 0 ? 0 : boundary(stamp, lower, data, (int) (base - lower), charset);
        int end = data.length;
        for (long n = base + PAGE; n < size - SLOP; n += PAGE) {
            int cut = boundary(stamp, lower, data, (int) (n - lower), charset);
            if (lower + cut > target) { end = cut; break; }
            start = cut;
        }
        return slice(stamp, lower + start, Arrays.copyOfRange(data, start, end), charset, target);
    }

    Page page(Stamp stamp, Hit hit, Charset charset) throws Exception {
        Page page = page(stamp, hit.offset(), charset);
        if (page.end() >= hit.offset() + hit.length()) return page;
        // Permit a match spanning two long-line pages to remain selected in one view.
        Page next = page(stamp, page.end(), page.charset());
        return decode(stamp, page.start(), join(page.raw(), next.raw()), page.charset());
    }

    /** Verify the cached suffix when SFTP metadata has not changed (coarse timestamp resolution). */
    boolean tailMatches(Page previous) throws Exception {
        if (previous == null || previous.end() != previous.stamp().size()) return false;
        int overlap = Math.min(256, previous.raw().length);
        byte[] sample = read(previous.end() - overlap, previous.end());
        return Arrays.equals(previous.raw(), previous.raw().length - overlap, previous.raw().length, sample, 0, overlap);
    }

    Page tail(Stamp stamp, Page previous, Charset charset) throws Exception {
        checkLimit(stamp);
        if (previous != null && previous.end() == previous.stamp().size() && stamp.size() > previous.end()
                && stamp.size() - previous.end() <= PAGE && previous.raw().length > 0
                && (file.remote() || sameLocalFile(previous.stamp(), stamp))
                && (charset == null || previous.charset().equals(charset))) {
            int overlap = Math.min(256, previous.raw().length);
            byte[] update = read(previous.end() - overlap, stamp.size());
            if (Arrays.equals(previous.raw(), previous.raw().length - overlap, previous.raw().length, update, 0, overlap)) {
                byte[] data = join(previous.raw(), Arrays.copyOfRange(update, overlap, update.length));
                // Use precisely the same grid as manual paging, including after a growth across the next cut.
                long grid = Math.max(0, stamp.size() - SLOP - 1) / PAGE * PAGE;
                if (grid < previous.start() && grid >= previous.end() - SLOP)
                    return page(stamp, -1, charset);
                // previous.raw() starts at a verified character boundary, as if at byte zero.
                int cut = grid > previous.start() ? boundary(stamp, 0, data, (int) (grid - previous.start()), previous.charset()) : 0;
                return slice(stamp, previous.start() + cut, Arrays.copyOfRange(data, cut, data.length),
                        previous.charset(), stamp.size() - 1);
            }
        }
        return page(stamp, -1, charset);
    }

    private static boolean sameLocalFile(Stamp before, Stamp after) {
        int separator = before.version().lastIndexOf('@');
        return separator < 0 || after.version().startsWith(before.version().substring(0, separator + 1));
    }

    private static byte[] join(byte[] first, byte[] second) {
        byte[] result = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    private static Page slice(Stamp stamp, long start, byte[] raw, Charset cs, long target) throws IOException {
        // Split dense pages at complete lines so millions of blank lines do not become Swing nodes.
        int begin = 0, lines = 0;
        int stride = wide(cs) ? 2 : 1;
        for (int i = 0; i + stride <= raw.length; i += stride) {
            if (!endsLine(raw, i, cs, stride)) continue;
            if (++lines < MAX_LINES) continue;
            int next = i + stride;
            if (target < start + next) return decode(stamp, start + begin, Arrays.copyOfRange(raw, begin, next), cs);
            begin = next;
            lines = 0;
        }
        return decode(stamp, start + begin, begin == 0 ? raw : Arrays.copyOfRange(raw, begin, raw.length), cs);
    }

    private static Page decode(Stamp stamp, long start, byte[] raw, Charset cs) throws IOException {
        int skip = start == 0 && cs.equals(bom(raw)) ? (cs.equals(UTF_8) ? 3 : 2) : 0;
        var decoded = CharBuffer.allocate(raw.length);
        var input = ByteBuffer.wrap(raw, skip, raw.length - skip);
        var status = cs.newDecoder().decode(input, decoded, start + raw.length < stamp.size());
        if (status.isError()) status.throwException();
        checkText(decoded.flip());
        var text = new StringBuilder(decoded.length());
        int[] positions = new int[decoded.length() + 1];
        int offset = skip;
        for (int i = 0; i < decoded.length(); i++) {
            char c = decoded.charAt(i);
            positions[text.length()] = offset;
            offset += width(raw, offset, cs);
            if (c == '\r') {
                if (i + 1 < decoded.length() && decoded.charAt(i + 1) == '\n') {
                    i++;
                    offset += width(raw, offset, cs);
                }
                c = '\n';
            } else if (Character.isHighSurrogate(c)) {
                text.append(c);
                positions[text.length()] = positions[text.length() - 1];
                c = decoded.charAt(++i);
                if (wide(cs)) offset += 2;
            }
            text.append(c);
        }
        positions[text.length()] = offset;
        return new Page(stamp, start, start + raw.length, text.toString(), cs, raw, Arrays.copyOf(positions, text.length()+1));
    }

    Hit search(Stamp stamp, Charset charset, String query, long from, boolean forward) throws Exception {
        return search(stamp, charset, query, from, forward, false);
    }

    Hit searchWrapped(Stamp stamp, Charset charset, String query, long from, boolean forward) throws Exception {
        return search(stamp, charset, query, from, forward, true);
    }

    private Hit search(Stamp stamp, Charset charset, String query, long from, boolean forward, boolean wrap) throws Exception {
        checkLimit(stamp);
        if (query == null || query.isEmpty()) return null;
        if (query.length() > 4096) throw new IOException("搜索内容最多 4096 个字符");
        if (charset == null) charset = detect(read(0, Math.min(stamp.size(), SLOP * 2)));
        var pattern = new LiteralSearch(query);
        long split = forward ? Math.clamp(from, 0L, stamp.size()) : Math.clamp(from, -1L, stamp.size() - 1) + 1;
        Hit result = scan(stamp, charset, pattern, forward ? split : 0, forward ? stamp.size() : split, forward);
        if (result != null || !wrap) return result;
        return scan(stamp, charset, pattern, forward ? 0 : split, forward ? split : stamp.size(), forward);
    }

    /** Only match starts in [start,end). Allow the final match to extend beyond the boundary. */
    private Hit scan(Stamp stamp, Charset charset, LiteralSearch pattern, long start, long end, boolean forward) throws Exception {
        int overlap = pattern.length() * 4 + 8;
        long cursor = forward ? start : end - 1;
        while (cursor >= start && cursor < end) {
            checkInterrupted();
            long lo = forward ? cursor : Math.max(start, cursor + 1 - SEARCH_BLOCK);
            long hi = forward ? Math.min(end, cursor + SEARCH_BLOCK) : cursor + 1;
            long base = Math.max(0, lo - SLOP) & ~1L;
            byte[] data = read(base, Math.min(stamp.size(), hi + overlap));
            int first = align(stamp, base, data, (int) (lo - base), charset);
            if (base == 0 && charset.equals(bom(data))) first = Math.max(first, charset.equals(UTF_8) ? 3 : 2);
            int last = align(stamp, base, data, (int) (hi - base), charset);
            if (last > first) {
                var buffer = CharBuffer.allocate(data.length);
                var status = charset.newDecoder().decode(ByteBuffer.wrap(data, first, data.length - first), buffer, false);
                if (status.isError()) status.throwException();
                String text = buffer.flip().toString();
                checkText(text);
                int max = Math.min(text.length(), new String(data, first, last - first, charset).length());
                int match = pattern.find(text, max, forward);
                if (match >= 0) {
                    long position = base + first + text.substring(0, match).getBytes(charset).length;
                    int length = text.substring(match, match + pattern.length()).getBytes(charset).length;
                    return new Hit(position, length);
                }
            }
            cursor = forward ? hi : lo - 1;
        }
        return null;
    }
}
