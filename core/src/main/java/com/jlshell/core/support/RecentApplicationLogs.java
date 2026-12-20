package com.jlshell.core.support;

import java.time.Instant;
import java.util.LinkedList;
import java.util.Objects;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Bounded in-memory notifications. Only explicit user-facing events belong here. */
public final class RecentApplicationLogs {
    public enum Category { CONNECTION, TRANSFER, AI, PLUGIN, OTHER }

    /** Memory-only navigation keys. Never retain a window, plugin, credential, or callback here. */
    public sealed interface Target permits Connection, Transfer, Plugin {}
    public record Connection(String profileId, String sessionId) implements Target {}
    public record Transfer(String sessionId) implements Target {}
    public record Plugin(String sessionId, String pageId, UUID turn) implements Target {}

    public record Entry(long id, Instant time, String level, String source, String message, int occurrences,
                        boolean unread, Target target) {
        public Category category() {
            return switch (source) {
                case "Connection" -> Category.CONNECTION;
                case "Transfer" -> Category.TRANSFER;
                case "AI" -> Category.AI;
                case "Plugin" -> Category.PLUGIN;
                default -> Category.OTHER;
            };
        }
        public boolean problem() {
            return "ERROR".equals(level) || "WARNING".equals(level) || "WARN".equals(level);
        }
        public boolean approvalPending() { return category() == Category.AI && "PENDING".equals(level); }
        public boolean important() { return problem() || "SUCCESS".equals(level) || approvalPending(); }
        private Entry read() {
            return unread ? new Entry(id, time, level, source, message, occurrences, false, target) : this;
        }
    }

    private static final RecentApplicationLogs SHARED = new RecentApplicationLogs();
    public static RecentApplicationLogs shared() { return SHARED; }
    private final LinkedList<Entry> entries = new LinkedList<>();
    private long sequence;
    private final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Consumer<Entry>> deliveries = new CopyOnWriteArrayList<>();

    public void append(Instant time, String level, String source, String message) {
        append(time, level, source, message, null);
    }

    public void append(Instant time, String level, String source, String message, Target target) {
        if (message == null || message.isBlank()) return;
        String body = message.length() > 8192 ? message.substring(0, 8192) + "…" : message;
        Entry entry;
        synchronized (entries) {
            int count = 1;
            long id = ++sequence;
            // Two AI tasks can finish together and have the same privacy-safe summary.
            if ("ERROR".equals(level) && !"AI".equals(source)) {
                var iterator = entries.iterator();
                while (iterator.hasNext()) {
                    Entry old = iterator.next();
                    if (old.level().equals(level) && old.source().equals(source) && old.message().equals(body)
                            && Objects.equals(target, old.target())
                            && !time.isBefore(old.time()) && time.isBefore(old.time().plusSeconds(5))) {
                        count += old.occurrences();
                        id = old.id();
                        iterator.remove();
                        break;
                    }
                }
            }
            entry = new Entry(id, time, level, source, body, count, !"INFO".equals(level), target);
            entries.addFirst(entry);
            while (entries.size() > 200) entries.removeLast();
        }
        changed();
        if (entry.important() && entry.occurrences() == 1) {
            for (Consumer<Entry> listener : deliveries) {
                try { listener.accept(entry); } catch (RuntimeException ignored) { /* Best effort. */ }
            }
        }
    }

    /** A request is transient. Closing it never dismisses another chat's request or a turn result. */
    public void dismissApproval(Plugin target) {
        boolean removed;
        synchronized (entries) {
            removed = entries.removeIf(e -> e.approvalPending() && target.equals(e.target()));
        }
        if (removed) changed();
    }

    public void markRead(Entry entry) {
        synchronized (entries) {
            var iterator = entries.listIterator();
            Entry current;
            do {
                if (!iterator.hasNext()) return;
                current = iterator.next();
            } while (current.id() != entry.id());
            if (!current.unread()) return;
            iterator.set(current.read());
        }
        changed();
    }

    public void markAllRead() {
        synchronized (entries) {
            entries.replaceAll(Entry::read);
        }
        changed();
    }

    /** A null category selects all entries. */
    public void clear(Category category) {
        synchronized (entries) { entries.removeIf(e -> category == null || e.category() == category); }
        changed();
    }

    private void changed() {
        for (Runnable listener : listeners) {
            try { listener.run(); } catch (RuntimeException ignored) { /* Never break the logging caller. */ }
        }
    }

    public List<Entry> snapshot() { synchronized (entries) { return List.copyOf(entries); } }
    public AutoCloseable subscribe(Runnable listener) { listeners.add(listener); return () -> listeners.remove(listener); }
    public AutoCloseable onImportant(Consumer<Entry> listener) {
        deliveries.add(listener);
        return () -> deliveries.remove(listener);
    }
}
