package com.jlshell.connectionpack.files;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HexFormat;

final class LocalFiles implements FileSession {
    private static final int LIMIT = 256 * 1024;

    @Override public String child(String directory, String name) {
        if (!FileSession.leaf(name)) throw new IllegalArgumentException();
        return Path.of(directory).resolve(name).toString();
    }

    @Override public Directory list(String directory) throws IOException {
        Path path = Path.of(directory).normalize();
        if (!path.isAbsolute() || directory.startsWith("//") || directory.startsWith("\\\\")) {
            throw new IllegalArgumentException();
        }
        String selected = null;
        if (Files.isRegularFile(path)) {
            selected = path.getFileName().toString();
            path = path.getParent();
        }
        var items = new ArrayList<Entry>();
        try (var stream = Files.newDirectoryStream(path)) {
            for (var file : stream) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                try {
                    var attributes = Files.readAttributes(file, BasicFileAttributes.class);
                    if (attributes.isDirectory() || attributes.isRegularFile()) {
                        items.add(new Entry(file.getFileName().toString(), attributes.isDirectory(),
                                attributes.size(), attributes.lastModifiedTime().toInstant()));
                    }
                } catch (IOException ignored) {
                    // A broken link or an inaccessible child should not hide the rest of the directory.
                }
            }
        }
        return new Directory(path.toString(), path.getParent() == null ? null : path.getParent().toString(), items, selected);
    }

    @Override public void read(String path, OutputStream output) throws IOException {
        Path file = Path.of(path);
        if (!Files.isRegularFile(file)) throw new IOException();
        Files.copy(file, output);
    }

    @Override public void upload(String directory, Path source) throws IOException {
        var target = Path.of(child(directory, source.getFileName().toString()));
        if (Files.exists(target) && Files.isSameFile(source, target)) return;
        download(source.toString(), target, true);
    }

    record Preview(String text, boolean binary, boolean truncated) {}

    static Preview preview(String path) throws IOException {
        Path file = Path.of(path);
        if (!Files.isRegularFile(file)) throw new IOException();
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(LIMIT + 1);
            for (byte value : bytes) {
                if (value == 0) {
                    var hex = new StringBuilder();
                    var format = HexFormat.ofDelimiter(" ");
                    int length = Math.min(4096, bytes.length);
                    for (int i = 0; i < length; i += 16) {
                        format.formatHex(hex, bytes, i, Math.min(length, i + 16)).append('\n');
                    }
                    return new Preview(hex.toString(), true, bytes.length > length);
                }
            }
            return new Preview(new String(bytes, 0, Math.min(bytes.length, LIMIT), StandardCharsets.UTF_8),
                    false, bytes.length > LIMIT);
        }
    }
}
