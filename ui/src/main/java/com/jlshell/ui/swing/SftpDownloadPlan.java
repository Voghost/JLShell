package com.jlshell.ui.swing;

import com.jlshell.core.session.SshSession;
import com.jlshell.sftp.model.RemoteFileType;
import com.jlshell.sftp.model.TransferRequest;
import com.jlshell.sftp.model.TransferResumeMode;
import com.jlshell.sftp.service.SftpService;
import com.jlshell.sftp.service.TransferProgressListener;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.swing.SwingSftpBrowser.Entry;
import com.jlshell.ui.swing.SwingSftpBrowser.Listing;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** A read-only preflight followed by ordered, cancellable downloads. Run on a worker thread. */
final class SftpDownloadPlan {
    private final Path root;
    private final Path realRoot;
    private final I18nService i18n;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<Path, BasicFileAttributes> existing = new HashMap<>();
    private int skipped;

    private SftpDownloadPlan(Path root, I18nService i18n) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        this.realRoot = this.root.toRealPath();
        if (!Files.isDirectory(realRoot)) throw new NotDirectoryException(root.toString());
        this.i18n = i18n;
    }

    static SftpDownloadPlan scan(Path root, List<Entry> selection, Function<String, Listing> list,
                                 BooleanSupplier cancelled, I18nService i18n) throws IOException {
        var plan = new SftpDownloadPlan(root, i18n);
        record Batch(Path parent, List<Entry> children) {}
        var pending = new ArrayDeque<Batch>();
        pending.add(new Batch(plan.root, selection));
        Set<Path> targets = new HashSet<>();
        while (!pending.isEmpty()) {
            var batch = pending.removeFirst();
            for (Entry child : batch.children) {
                if (cancelled.getAsBoolean()) throw new CancellationException();
                if (!child.directory() && child.type() != RemoteFileType.FILE) {
                    plan.skipped++;
                    continue;
                }
                String name = child.name();
                if (!SwingSftpBrowser.validName(name)) throw plan.conflict(name);
                Path target = batch.parent.resolve(name);
                if (!batch.parent.equals(target.getParent()) || !targets.add(target)) throw plan.conflict(name);
                String relative = plan.root.relativize(target).toString();
                var before = plan.attributes(target);
                if (before != null) {
                    if (child.directory() ? !before.isDirectory() : !before.isRegularFile()) throw plan.conflict(relative);
                    plan.existing.put(target, before);
                }
                plan.entries.add(new Entry(child.path(), relative, child.type(), child.directory() ? 0 : child.size(),
                        child.modified(), child.permissions(), child.uid(), child.gid()));
                if (child.directory()) {
                    Listing listing = list.apply(child.path());
                    if (cancelled.getAsBoolean()) throw new CancellationException();
                    // All selections come from canonical parent listings. Reject redirects
                    // (including a directory replaced with a symlink during traversal).
                    if (!child.path().equals(listing.path())) throw plan.conflict(relative);
                    for (Entry nested : listing.entries()) {
                        if (!SwingSftpBrowser.join(child.path(), nested.name()).equals(nested.path()))
                            throw plan.conflict(nested.name());
                    }
                    pending.addLast(new Batch(target, listing.entries()));
                }
            }
        }
        return plan;
    }

    List<Entry> entries() { return entries; }
    int skipped() { return skipped; }
    boolean overwrite() { return existing.values().stream().anyMatch(BasicFileAttributes::isRegularFile); }

    private IOException conflict(String name) {
        return new IOException(i18n.get("sftp.downloadConflict", name));
    }

    private BasicFileAttributes attributes(Path path) throws IOException {
        try {
            var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink() || attrs.isOther()) throw conflict(path.toString());
            return attrs;
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    private void checkDestination(Path path) throws IOException {
        if (!path.startsWith(root) || path.equals(root) || !root.toRealPath().equals(realRoot))
            throw conflict(path.toString());
        for (Path parent = path.getParent(); !parent.equals(root); parent = parent.getParent()) {
            var attr = attributes(parent);
            if (attr == null || !attr.isDirectory()) throw conflict(parent.toString());
        }
        var before = existing.get(path);
        var now = attributes(path);
        if (before == null ? now != null : now == null || !Objects.equals(before.fileKey(), now.fileKey())
                || before.isDirectory() != now.isDirectory()
                || before.isRegularFile() && (before.size() != now.size() || !before.lastModifiedTime().equals(now.lastModifiedTime())))
            throw conflict(path.toString());
    }

    void download(Entry entry, SftpService service, SshSession session, TransferProgressListener listener) throws IOException {
        if (listener.isCancelled()) throw new CancellationException();
        Path target = root.resolve(entry.name()).normalize();
        checkDestination(target);
        boolean replace = existing.containsKey(target);
        if (entry.directory()) {
            if (!replace) Files.createDirectory(target);
            return;
        }

        // Reserve new names exclusively. A confirmed overwrite is staged beside the
        // original so a failed or cancelled transfer cannot remove the original.
        Path output = replace ? Files.createTempFile(target.getParent(), ".jlshell-", ".part") : Files.createFile(target);
        boolean complete = false;
        try {
            var request = new TransferRequest(output, entry.path(), TransferResumeMode.OVERWRITE, 64 * 1024);
            service.download(session, request, listener).join();
            if (listener.isCancelled()) throw new CancellationException();
            if (replace) {
                checkDestination(target);
                Files.move(output, target, StandardCopyOption.REPLACE_EXISTING);
            }
            complete = true;
        } finally {
            if (!complete) Files.deleteIfExists(output);
        }
    }
}
