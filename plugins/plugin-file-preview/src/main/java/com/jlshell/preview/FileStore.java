package com.jlshell.preview;

import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.host.HostExtensions.FileRef;
import com.jlshell.program.api.ProgramFileService;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

/** All methods run on the plugin's I/O executor. Remote writes use the host's CAS/backup contract. */
final class FileStore {
    static final int TEXT_LIMIT = 1024 * 1024;
    static final int IMAGE_LIMIT = 32 * 1024 * 1024;
    static final class EditLimit extends IOException {
        EditLimit() { super("超过编辑限制（1 MiB 或 20,000 行），请使用只读预览"); }
    }
    record Loaded(byte[] bytes, String sha256, Path localTarget) {}
    private final ProgramPluginContext context;

    FileStore(ProgramPluginContext context) { this.context = context; }

    Loaded read(FileRef file, int limit) throws Exception {
        if (file.directory()) throw new IOException("请选择文件");
        if (file.remote()) {
            var files = context.workspace().files(file.sessionId());
            var stat = files.stat(file.path()).get(30, TimeUnit.SECONDS);
            if (stat.directory()) throw new IOException("请选择文件");
            checkSize(stat.size(), limit);
            // Range reads enforce the limit even when the file grows after stat().
            var output = new ByteArrayOutputStream();
            while (output.size() <= limit) {
                int chunk = Math.min(256 * 1024, limit + 1 - output.size());
                byte[] data = files.readRange(file.path(), output.size(), chunk).get(30, TimeUnit.SECONDS);
                if (data.length > chunk) throw new IOException("文件服务返回了超出范围的数据");
                output.write(data);
                if (data.length < chunk) break;
            }
            byte[] bytes = output.toByteArray();
            checkSize(bytes, limit);
            return new Loaded(bytes, hash(bytes), null);
        }
        Path target = Path.of(file.path()).toRealPath();
        if (!Files.isRegularFile(target)) throw new IOException("请选择普通文件");
        checkSize(Files.size(target), limit);
        byte[] bytes;
        try (var input = Files.newInputStream(target)) { bytes = input.readNBytes(limit + 1); }
        checkSize(bytes, limit);
        return new Loaded(bytes, hash(bytes), target);
    }

    String write(FileRef file, Loaded expected, byte[] content) throws Exception {
        checkSize(content, TEXT_LIMIT);
        if (file.remote()) {
            var result = context.workspace().files(file.sessionId()).write(new ProgramFileService.WriteRequest(
                    file.path(), content, expected.sha256(), false, true)).get(60, TimeUnit.SECONDS);
            return result.backupPath();
        }
        return writeLocal(file, expected, content);
    }

    private synchronized String writeLocal(FileRef file, Loaded expected, byte[] content) throws Exception {
        Path target = Path.of(file.path()).toRealPath();
        if (!target.equals(expected.localTarget())) throw new IOException("文件链接目标已改变，请重新打开后编辑");
        Loaded current = read(file, TEXT_LIMIT);
        if (!expected.sha256().equals(current.sha256())) throw new IOException("文件已被其他程序修改，请重新加载后对比，当前修改仍保留");
        Path pending = Files.createTempFile(target.getParent(), ".jlshell-edit-", ".tmp");
        Path backup = null;
        try {
            Files.write(pending, content);
            if (Files.getFileAttributeView(target, PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(pending, Files.getPosixFilePermissions(target));
            } else {
                var acl = Files.getFileAttributeView(target, java.nio.file.attribute.AclFileAttributeView.class);
                if (acl != null) Files.getFileAttributeView(pending, java.nio.file.attribute.AclFileAttributeView.class).setAcl(acl.getAcl());
            }
            backup = Files.createTempFile(target.getParent(), "." + target.getFileName() + ".jlshell-", ".bak");
            Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            if (!expected.sha256().equals(read(file, TEXT_LIMIT).sha256())) throw new IOException("保存期间文件发生变化，已停止写入");
            Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return backup.toString();
        } finally { Files.deleteIfExists(pending); }
    }

    static void checkSize(byte[] bytes, int limit) throws IOException {
        checkSize(bytes.length, limit);
    }
    private static void checkSize(long size, int limit) throws IOException {
        if (size <= limit) return;
        if (limit == TEXT_LIMIT) throw new EditLimit();
        throw new IOException("文件超过预览限制（图片 32 MiB）");
    }
    static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
