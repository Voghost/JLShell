package com.jlshell.plugin.api.capability;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.jlshell.plugin.api.model.RemoteFile;

public interface FileExplorer {

    CompletableFuture<List<RemoteFile>> listDirectory(String path);

    CompletableFuture<byte[]> readFile(String path);

    CompletableFuture<Void> writeFile(String path, byte[] content);

    CompletableFuture<Void> deleteFile(String path);

    default CompletableFuture<com.jlshell.program.api.ProgramFileService.Content> readVersioned(String path) { return unsupported(); }
    default CompletableFuture<com.jlshell.program.api.ProgramFileService.WriteResult> writeAtomic(com.jlshell.program.api.ProgramFileService.WriteRequest request) { return unsupported(); }
    default CompletableFuture<RemoteFile> stat(String path) { return unsupported(); }
    default CompletableFuture<Void> rename(String source, String target) { return unsupported(); }
    default CompletableFuture<Void> createDirectory(String path, boolean recursive) { return unsupported(); }
    /**
     * Reads a byte range without loading the whole file. The JLShell desktop host accepts up to
     * 4 MiB per call and returns fewer bytes at EOF. Implementations may reject unsupported
     * ranges. See {@link com.jlshell.program.api.ProgramFileService#readRange(String, long, int)}.
     */
    default CompletableFuture<byte[]> readRange(String path, long offset, int length) { return unsupported(); }
    record Progress(long transferred, long total) {}
    /** Cancellation is cooperative and does not undo transferred bytes. */
    default CompletableFuture<Void> upload(java.nio.file.Path local, String remote,
            java.util.function.Consumer<Progress> progress, java.util.function.BooleanSupplier cancelled) { return unsupported(); }
    default CompletableFuture<Void> download(String remote, java.nio.file.Path local,
            java.util.function.Consumer<Progress> progress, java.util.function.BooleanSupplier cancelled) { return unsupported(); }
    private static <T> CompletableFuture<T> unsupported() {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("File operation unavailable"));
    }

}
