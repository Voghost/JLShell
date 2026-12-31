package com.jlshell.ui.swing;

import com.jlshell.core.session.SshSession;
import com.jlshell.sftp.model.RemoteFileType;
import com.jlshell.sftp.model.TransferRequest;
import com.jlshell.sftp.service.SftpService;
import com.jlshell.sftp.service.TransferProgressListener;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.SwingSftpBrowser.Entry;
import com.jlshell.ui.swing.SwingSftpBrowser.Listing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static com.jlshell.sftp.model.RemoteFileType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

class SftpDownloadPlanTest {
    @TempDir Path root;
    private final I18nService i18n = new I18nService(Locale.ENGLISH);
    private final SftpService service = mock(SftpService.class);
    private final SshSession session = mock(SshSession.class);

    private static Entry entry(String parent, String name, RemoteFileType type) {
        return new Entry(parent + "/" + name, name, type, 42, null, "", null, null);
    }

    private SftpDownloadPlan scan(Function<String, Listing> list) throws IOException {
        return SftpDownloadPlan.scan(root, List.of(entry("/home", "src", DIRECTORY)), list, () -> false, i18n);
    }

    private void download(SftpDownloadPlan plan) throws IOException {
        for (Entry item : plan.entries()) plan.download(item, service, session, TransferProgressListener.NO_OP);
    }

    @Test void mixedSelectionPreservesEmptyFoldersAndNamesAndSkipsLinksAndDevices() throws Exception {
        var plan = SftpDownloadPlan.scan(root, List.of(entry("/home", "src", DIRECTORY), entry("/home", "f.txt", FILE)),
                path -> new Listing(path, switch (path) {
                    case "/home/src" -> List.of(entry(path, "空 目录", DIRECTORY), entry(path, "test", DIRECTORY),
                            entry(path, "loop", SYMLINK), entry(path, "device", OTHER), entry(path, "f.txt", FILE));
                    case "/home/src/test" -> List.of(entry(path, "f.txt", FILE));
                    case "/home/src/空 目录" -> List.of();
                    default -> fail("Unexpected listing " + path);
                }), () -> false, i18n);
        assertFalse(plan.overwrite());
        assertEquals(2, plan.skipped());
        assertEquals(6, plan.entries().size());
        assertFalse(Files.exists(root.resolve("src")), "Scan must not write anything");
        when(service.download(eq(session), any(), any())).thenAnswer(call -> {
            TransferRequest request = call.getArgument(1);
            Files.writeString(request.localPath(), request.remotePath());
            return CompletableFuture.completedFuture(null);
        });
        download(plan);
        assertTrue(Files.isDirectory(root.resolve("src/空 目录")));
        for (String path : List.of("f.txt", "src/f.txt", "src/test/f.txt"))
            assertEquals("/home/" + path, Files.readString(root.resolve(path)));
        assertFalse(Files.exists(root.resolve("src/loop")));
        assertFalse(Files.exists(root.resolve("src/device")));
        verify(service, times(3)).download(any(), any(), any());
    }

    @Test void rejectsTraversalRedirectsDuplicateNamesAndFileDirectoryConflictsBeforeWriting() throws Exception {
        for (String bad : List.of("../outside", "..", "one/two", "one\\two", "/tmp/absolute")) {
            assertThrows(IOException.class, () -> scan(path -> new Listing(path, List.of(entry(path, bad, FILE)))));
        }
        assertThrows(IOException.class, () -> scan(path -> new Listing("/home", List.of())));
        assertThrows(IOException.class, () -> scan(path -> new Listing(path, List.of(entry("/elsewhere", "a", FILE)))));
        assertThrows(IOException.class, () -> scan(path -> new Listing(path, List.of(entry(path, "a", FILE), entry(path, "a", DIRECTORY)))));
        Files.writeString(root.resolve("src"), "original");
        assertThrows(IOException.class, () -> scan(path -> new Listing(path, List.of())));
        assertEquals("original", Files.readString(root.resolve("src")));
        verifyNoInteractions(service);
    }

    @Test void rejectsExistingLocalLinksAndLinksSwappedInAfterScan() throws Exception {
        var elsewhere = Files.createDirectory(root.resolveSibling(root.getFileName() + "-other"));
        try {
            var link = root.resolve("src");
            try { Files.createSymbolicLink(link, elsewhere); }
            catch (IOException | UnsupportedOperationException unavailable) { assumeTrue(false, "No symlink support"); }
            assertThrows(IOException.class, () -> scan(path -> new Listing(path, List.of())));
            Files.delete(link);
            var plan = scan(path -> new Listing(path, List.of(entry(path, "file", FILE))));
            plan.download(plan.entries().getFirst(), service, session, TransferProgressListener.NO_OP);
            Files.delete(link);
            Files.createSymbolicLink(link, elsewhere);
            assertThrows(IOException.class, () -> plan.download(plan.entries().getLast(), service, session, TransferProgressListener.NO_OP));
            assertFalse(Files.exists(elsewhere.resolve("file")));
            verifyNoInteractions(service);
        } finally {
            Files.delete(elsewhere);
        }
    }

    @Test void protectsNestedExistingFileOnErrorOrChangeThenCommitsApprovedReplacement() throws Exception {
        Path original = Files.writeString(Files.createDirectory(root.resolve("src")).resolve("test.txt"), "before");
        Function<String, Listing> list = path -> new Listing(path, List.of(entry(path, "test.txt", FILE)));
        var plan = scan(list);
        assertTrue(plan.overwrite());
        when(service.download(any(), any(), any())).thenReturn(CompletableFuture.failedFuture(new IOException("offline")));
        assertThrows(CompletionException.class, () -> download(plan));
        assertEquals("before", Files.readString(original));
        try (var paths = Files.list(original.getParent())) { assertEquals(1, paths.count()); }
        Files.writeString(original, "user changed it");
        assertThrows(IOException.class, () -> download(plan));
        when(service.download(any(), any(), any())).thenAnswer(call -> {
            TransferRequest request = call.getArgument(1);
            Files.writeString(request.localPath(), "new content");
            return CompletableFuture.completedFuture(null);
        });
        download(scan(list));
        assertEquals("new content", Files.readString(original));
    }

    @Test void cancellingScanOrTransferLeavesNoPartialFiles() throws Exception {
        var cancel = new AtomicBoolean();
        assertThrows(CancellationException.class, () -> SftpDownloadPlan.scan(root,
                List.of(entry("/home", "src", DIRECTORY)), path -> {
                    cancel.set(true);
                    return new Listing(path, List.of());
                }, cancel::get, i18n));
        assertFalse(Files.exists(root.resolve("src")));
        cancel.set(false);
        var plan = scan(path -> new Listing(path, List.of(entry(path, "a", FILE))));
        when(service.download(any(), any(), any())).thenAnswer(call -> {
            cancel.set(true);
            return CompletableFuture.completedFuture(null);
        });
        var listener = new TransferProgressListener() {
            @Override public boolean isCancelled() { return cancel.get(); }
        };
        assertThrows(CancellationException.class, () -> {
            for (var item : plan.entries()) plan.download(item, service, session, listener);
        });
        assertFalse(Files.exists(root.resolve("src/a")));
    }
}
