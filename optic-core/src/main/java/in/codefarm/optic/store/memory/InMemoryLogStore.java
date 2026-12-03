package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.store.spi.LogPage;
import in.codefarm.optic.store.spi.LogSearch;
import in.codefarm.optic.store.spi.LogStore;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.jspecify.annotations.Nullable;

/**
 * Ring buffer of the most recent log records with a traceId index (LLD §7.3). Text search is a case-insensitive
 * {@code contains} over message and logger, which is fast enough at the default 10,000 records.
 */
public final class InMemoryLogStore implements LogStore {

    private final @Nullable LogRecord[] ring;
    private final Map<String, ArrayDeque<Long>> sequencesByTrace = new HashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private long nextSequence;

    public InMemoryLogStore(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.ring = new LogRecord[capacity];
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
        lock.readLock().lock();
        try {
            List<LogRecord> page = new ArrayList<>(search.limit());
            Iterator<Long> sequences = newestFirst(search.traceId());
            while (sequences.hasNext()) {
                LogRecord candidate = recordAt(sequences.next());
                if (candidate != null && matches(candidate, search, text)) {
                    if (page.size() == search.limit()) {
                        return new LogPage(page, page.getLast().timestamp());
                    }
                    page.add(candidate);
                }
            }
            return new LogPage(page, null);
        } finally {
            lock.readLock().unlock();
        }
    }

    public int size() {
        lock.readLock().lock();
        try {
            return (int) Math.min(nextSequence, ring.length);
        } finally {
            lock.readLock().unlock();
        }
    }

    private void append(LogRecord log) {
        int slot = slotOf(nextSequence);
        LogRecord overwritten = ring[slot];
        if (overwritten != null && overwritten.traceId() != null) {
            unindex(overwritten.traceId());
        }
        ring[slot] = log;
        if (log.traceId() != null) {
            sequencesByTrace
                    .computeIfAbsent(log.traceId(), id -> new ArrayDeque<>())
                    .addLast(nextSequence);
        }
        nextSequence++;
    }

    /** The overwritten record is the oldest of its trace, so it is always first in that trace's deque. */
    private void unindex(String traceId) {
        ArrayDeque<Long> sequences = sequencesByTrace.get(traceId);
        if (sequences != null) {
            sequences.pollFirst();
            if (sequences.isEmpty()) {
                sequencesByTrace.remove(traceId);
            }
        }
    }

    private Iterator<Long> newestFirst(@Nullable String traceId) {
        if (traceId != null) {
            ArrayDeque<Long> sequences = sequencesByTrace.get(traceId);
            return sequences == null ? List.<Long>of().iterator() : sequences.descendingIterator();
        }
        long oldest = Math.max(0, nextSequence - ring.length);
        return new Iterator<>() {
            private long next = nextSequence - 1;

            @Override
            public boolean hasNext() {
                return next >= oldest;
            }

            @Override
            public Long next() {
                return next--;
            }
        };
    }

    private @Nullable LogRecord recordAt(long sequence) {
        return ring[slotOf(sequence)];
    }

    private int slotOf(long sequence) {
        return (int) (sequence % ring.length);
    }

    private static boolean matches(LogRecord log, LogSearch search, @Nullable String lowerCaseText) {
        Instant before = search.before();
        return search.instances().matches(log.instance())
                && (search.minLevel() == null || log.level().isAtLeast(search.minLevel()))
                && (search.traceId() == null || search.traceId().equals(log.traceId()))
                && (before == null || log.timestamp().isBefore(before))
                && (lowerCaseText == null || containsText(log, lowerCaseText));
    }

    private static boolean containsText(LogRecord log, String lowerCaseText) {
        return log.message().toLowerCase(Locale.ROOT).contains(lowerCaseText)
                || log.logger().toLowerCase(Locale.ROOT).contains(lowerCaseText);
    }
}
