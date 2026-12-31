package com.jlshell.connectionpack.files;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/** One worker per tab. Paths stay in the server's namespace until the user picks a local file. */
interface FileSession extends AutoCloseable {
    record Entry(String name, boolean directory, long size, Instant modified) {}

    record Directory(String path, String parent, List<Entry> entries, String selected) {
        public Directory {
            entries = entries.stream().filter(item -> leaf(item.name()))
                    .sorted(Comparator.comparing(Entry::directory).reversed()
                            .thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        }
    }

    Directory list(String directory) throws IOException;
    void read(String path, OutputStream output) throws IOException;
    void upload(String directory, Path source) throws IOException;

    @Override default void close() throws IOException {}

    static boolean leaf(String name) {
        return name != null && !name.isEmpty() && !name.equals(".") && !name.equals("..")
                && !name.contains("/") && !name.contains("\\")
                && name.chars().noneMatch(Character::isISOControl);
    }

    default String child(String directory, String name) {
        if (!leaf(name)) throw new IllegalArgumentException();
        return directory + (directory.endsWith("/") ? "" : "/") + name;
    }

    static String parent(String path) {
        return path.equals("/") ? null : path.substring(0, Math.max(path.lastIndexOf('/'), 1));
    }

    /** Never expose a partial download or truncate the previous file on a failed transfer. */
    default void download(String path, Path target, boolean replace) throws IOException {
        Path temporary = Files.createTempFile(target.toAbsolutePath().getParent(), ".jlshell-", ".part");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                read(path, output);
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (replace) Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temporary, target);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
