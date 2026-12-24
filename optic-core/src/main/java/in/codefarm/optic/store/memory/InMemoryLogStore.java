package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.store.spi.LogPage;
import in.codefarm.optic.store.spi.LogSearch;
import in.codefarm.optic.store.spi.LogStore;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * The most recent log records with a traceId index (LLD §7.3). When full, the application with the most records loses
 * its oldest one, so a noisy service cannot push out the logs of the others (LLD §20.5). Text search is a
 * case-insensitive {@code contains} over message and logger, which is fast enough at the default 10,000 records.
 */
public final class InMemoryLogStore implements LogStore {

    private final int capacity;
    private final Map<String, Deque<Entry>> byApplication = new HashMap<>();
    private final Map<String, LinkedHashSet<Entry>> byTrace = new HashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private int size;

    public InMemoryLogStore(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    @Override
    public void write(List<LogRecord> records) {
        lock.writeLock().lock();
        try {
            records.forEach(this::append);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public LogPage find(LogSearch search) {
        String text = search.text() == null || search.text().isBlank()
                ? null
                : search.text().toLowerCase(Locale.ROOT);
        List<LogRecord> matches = new ArrayList<>();
        lock.readLock().lock();
        try {
            forEachCandidate(search.traceId(), entry -> {
                if (matches(entry.log, search, text)) {
                    matches.add(entry.log);
                }
            });
        } finally {
            lock.readLock().unlock();
        }
        // Services deliver in batches, so arrival order is not time order, and the page cursor is a timestamp.
        matches.sort(Comparator.comparing(LogRecord::timestamp).reversed());
        if (matches.size() <= search.limit()) {
            return new LogPage(matches, null);
        }
        List<LogRecord> page = matches.subList(0, search.limit());
        return new LogPage(page, page.getLast().timestamp());
    }

    public int size() {
        lock.readLock().lock();
        try {
            return size;
        } finally {
            lock.readLock().unlock();
        }
    }

    private void append(LogRecord log) {
        var entry = new Entry(log);
        byApplication
                .computeIfAbsent(log.instance().application(), application -> new ArrayDeque<>())
                .addLast(entry);
        if (log.traceId() != null) {
            byTrace.computeIfAbsent(log.traceId(), id -> new LinkedHashSet<>()).add(entry);
        }
        size++;
        if (size > capacity) {
            evictFromLargest();
        }
    }

    private void evictFromLargest() {
        Deque<Entry> largest = byApplication.values().stream()
                .max(Comparator.comparingInt(Deque::size))
                .orElseThrow();
        LogRecord evicted = unindex(largest.removeFirst());
        if (largest.isEmpty()) {
            byApplication.remove(evicted.instance().application());
        }
        size--;
    }

    private LogRecord unindex(Entry entry) {
        String traceId = entry.log.traceId();
        if (traceId != null) {
            byTrace.computeIfPresent(traceId, (id, entries) -> {
                entries.remove(entry);
                return entries.isEmpty() ? null : entries;
            });
        }
        return entry.log;
    }

    /** Newest arrivals first, so records with the same timestamp keep that order after sorting. */
    private void forEachCandidate(@Nullable String traceId, Consumer<Entry> action) {
        if (traceId != null) {
            LinkedHashSet<Entry> entries = byTrace.get(traceId);
            if (entries != null) {
                entries.reversed().forEach(action);
            }
            return;
        }
        byApplication.values().forEach(entries -> entries.descendingIterator().forEachRemaining(action));
    }

    private static boolean matches(LogRecord log, LogSearch search, @Nullable String lowerCaseText) {
        Instant before = search.before();
        return search.instances().matches(log.instance())
                && (search.minLevel() == null || log.level().isAtLeast(search.minLevel()))
                && (before == null || log.timestamp().isBefore(before))
                && (lowerCaseText == null || containsText(log, lowerCaseText));
    }

    private static boolean containsText(LogRecord log, String lowerCaseText) {
        return log.message().toLowerCase(Locale.ROOT).contains(lowerCaseText)
                || log.logger().toLowerCase(Locale.ROOT).contains(lowerCaseText);
    }

    /** Compared by identity: two equal log lines are still two entries. */
    private static final class Entry {
        private final LogRecord log;

        Entry(LogRecord log) {
            this.log = log;
        }
    }
}
