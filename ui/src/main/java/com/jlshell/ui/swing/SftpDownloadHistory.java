package com.jlshell.ui.swing;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/** Recent successful downloads for the current application run. Accessed on the EDT. */
final class SftpDownloadHistory {
    private static final int MAX_DOWNLOADS = 100;
    private static final Deque<Download> downloads = new ArrayDeque<>();

    record Download(UUID browser, String name, Path path, long size) {}

    private SftpDownloadHistory() {}

    static void add(Download download) {
        downloads.addFirst(download);
        if (downloads.size() > MAX_DOWNLOADS) downloads.removeLast();
    }

    static List<Download> recent() {
        return List.copyOf(downloads);
    }
}
