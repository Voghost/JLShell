package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class SftpTransferProgressTest {
    @Test void sumsBytesAcrossFilesAndKeepsFinishedFilesInTheTotal() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var progress = new SftpTransferProgress(new I18nService(Locale.ENGLISH), bytes -> bytes + " B", error -> fail(error));
            progress.begin(List.of(new SftpTransferProgress.File("first", 100),
                    new SftpTransferProgress.File("second", 300)));
            progress.update(0, 50, 100, 40);
            assertEquals(.125, progress.fraction());
            assertTrue(progress.summary("Upload").contains("50 B / 400 B"));
            assertEquals("40 B/s", progress.rate());
            progress.complete(0);
            progress.update(1, 100, 300, 80);
            assertEquals(.50, progress.fraction());
            assertTrue(progress.summary("Upload").contains("1/2 files"));
            progress.finish(true);
            assertEquals(.50, progress.fraction());
        });
    }

    @Test void folderProgressAdjustsTotalsWhenAFileSizeChangesAndCountsEmptyFolders() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var progress = new SftpTransferProgress(new I18nService(Locale.ENGLISH), bytes -> bytes + " B", error -> fail(error));
            progress.begin(List.of(new SftpTransferProgress.File("src", 0),
                    new SftpTransferProgress.File("src/main.py", 200), new SftpTransferProgress.File("src/empty", 0)), true);
            progress.complete(0);
            progress.update(1, 40, 80, 40);
            assertEquals(.5, progress.fraction());
            assertTrue(progress.summary("Download").contains("1/3 items"));
            assertTrue(progress.summary("Download").contains("40 B / 80 B"));
            progress.complete(1);
            progress.complete(2);
            progress.finish(false);
            assertEquals(1, progress.fraction());
        });
    }

    @Test void tracksBatchesOfEmptyFilesByCount() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var progress = new SftpTransferProgress(new I18nService(Locale.ENGLISH), String::valueOf, error -> fail(error));
            progress.begin(List.of(new SftpTransferProgress.File("first", 0),
                    new SftpTransferProgress.File("second", 0)));
            progress.complete(0);
            assertEquals(.50, progress.fraction());
            progress.complete(1);
            progress.finish(false);
            assertEquals(1.0, progress.fraction());
        });
    }
}
