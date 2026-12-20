package com.jlshell.core.support;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class RecentApplicationLogsTest {
    @Test void approvalsAreDismissedByTargetAndNeverRedeliverOrAffectResults() {
        var logs = new RecentApplicationLogs();
        var count = new AtomicInteger();
        logs.onImportant(e -> count.incrementAndGet());
        var first = new RecentApplicationLogs.Plugin(null, "agent", java.util.UUID.randomUUID());
        var second = new RecentApplicationLogs.Plugin("session", "agent", java.util.UUID.randomUUID());
        logs.append(Instant.EPOCH, "SUCCESS", "AI", "JLShell AI", first);
        logs.append(Instant.EPOCH, "PENDING", "AI", "JLShell AI", first);
        logs.append(Instant.EPOCH, "PENDING", "AI", "JLShell AI", second);
        assertTrue(logs.snapshot().getFirst().approvalPending());
        assertTrue(logs.snapshot().getFirst().unread());
        assertFalse(logs.snapshot().getFirst().problem());
        logs.markAllRead();
        logs.dismissApproval(first);
        logs.dismissApproval(first);
        assertEquals(2, logs.snapshot().size());
        assertEquals(second, logs.snapshot().getFirst().target());
        assertFalse(logs.snapshot().getLast().approvalPending());
        logs.clear(RecentApplicationLogs.Category.AI);
        logs.dismissApproval(second);
        assertTrue(logs.snapshot().isEmpty());
        assertEquals(3, count.get());
    }

    @Test void groupedErrorsAndReadActionsNeverReplayNativeNotifications() throws Exception {
        var logs = new RecentApplicationLogs();
        var count = new AtomicInteger();
        var listener = logs.onImportant(e -> count.incrementAndGet());
        logs.append(Instant.EPOCH, "INFO", "Connection", "connecting");
        logs.append(Instant.EPOCH, "ERROR", "Connection", "one");
        logs.append(Instant.EPOCH, "ERROR", "Connection", "two");
        logs.append(Instant.EPOCH.plusSeconds(2), "ERROR", "Connection", "one");
        assertEquals(2, logs.snapshot().getFirst().occurrences());
        assertEquals(2, count.get());
        logs.append(Instant.EPOCH.plusSeconds(9), "ERROR", "Connection", "one");
        logs.append(Instant.EPOCH.plusSeconds(10), "SUCCESS", "AI", "task");
        logs.append(Instant.EPOCH.plusSeconds(10), "SUCCESS", "AI", "task");
        assertEquals(5, count.get());
        assertEquals(5, logs.snapshot().stream().filter(RecentApplicationLogs.Entry::unread).count());
        logs.markAllRead();
        assertTrue(logs.snapshot().stream().noneMatch(RecentApplicationLogs.Entry::unread));
        logs.clear(RecentApplicationLogs.Category.CONNECTION);
        assertEquals(2, logs.snapshot().size());
        logs.clear(null);
        assertTrue(logs.snapshot().isEmpty());
        listener.close();
        logs.append(Instant.EPOCH, "ERROR", "Plugin", "error");
        assertEquals(5, count.get());
    }

    @Test void equalSummariesKeepTheirOwnDestinationsAndSingleReadDoesNotRedeliver() {
        var logs = new RecentApplicationLogs();
        var count = new AtomicInteger();
        logs.onImportant(e -> count.incrementAndGet());
        var one = new RecentApplicationLogs.Connection("one", null);
        var two = new RecentApplicationLogs.Connection("two", null);
        logs.append(Instant.EPOCH, "ERROR", "Connection", "failed", one);
        var first = logs.snapshot().getFirst();
        logs.append(Instant.EPOCH, "ERROR", "Connection", "failed", two);
        logs.append(Instant.EPOCH.plusSeconds(1), "ERROR", "Connection", "failed", one);
        assertEquals(2, logs.snapshot().size());
        assertEquals(first.id(), logs.snapshot().getFirst().id());
        assertEquals(2, logs.snapshot().getFirst().occurrences());
        logs.markRead(first);
        assertEquals(one, logs.snapshot().getFirst().target());
        assertFalse(logs.snapshot().getFirst().unread());
        assertTrue(logs.snapshot().getLast().unread());
        assertEquals(2, count.get());
        logs.append(Instant.EPOCH, "SUCCESS", "AI", "done");
        logs.append(Instant.EPOCH, "SUCCESS", "AI", "done");
        logs.markRead(logs.snapshot().getFirst());
        assertTrue(logs.snapshot().get(1).unread());
        assertEquals(4, count.get());
    }

    @Test void boundsEntriesAndMessagesAndUnsubscribes() throws Exception {
        var logs = new RecentApplicationLogs(); var count = new AtomicInteger();
        var listener = logs.subscribe(count::incrementAndGet);
        for (int i=0;i<250;i++) logs.append(Instant.EPOCH,"INFO","test","entry-"+i);
        var snapshot=logs.snapshot(); assertEquals(200,snapshot.size());
        assertEquals("entry-249",snapshot.getFirst().message()); assertEquals("entry-50",snapshot.getLast().message());
        logs.append(Instant.EPOCH,"ERROR","test","x".repeat(20000));
        assertTrue(logs.snapshot().getFirst().message().length()<=8193);
        assertEquals("entry-249",snapshot.getFirst().message());
        listener.close(); logs.append(Instant.EPOCH,"INFO","test","after close"); assertEquals(251,count.get());
    }
}
