package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.store.spi.TraceDetail;
import in.codefarm.optic.store.spi.TraceSearch;
import in.codefarm.optic.store.spi.TraceStore;
import in.codefarm.optic.store.spi.TraceSummary;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * Bounded in-memory {@link TraceStore} (LLD §7.2). Keeps the most recent {@code maxTraces} traces plus two
 * reservoirs that survive bursts: the most recent error traces and the slowest traces of the retention window.
 */
public final class InMemoryTraceStore implements TraceStore {

    private final Clock clock;
    private final Limits limits;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Map<String, TraceEntry> retained = new HashMap<>();
    private final LinkedHashMap<String, TraceEntry> recent = new LinkedHashMap<>();
    private final LinkedHashMap<String, TraceEntry> errors = new LinkedHashMap<>();
    private final List<TraceEntry> slowest = new ArrayList<>();
    private final LongAdder droppedSpans = new LongAdder();

    public InMemoryTraceStore(Clock clock, Limits limits) {
        this.clock = clock;
        this.limits = limits;
    }

    @Override
    public void write(List<SpanRecord> spans) {
        if (spans.isEmpty()) {
            return;
        }
        lock.writeLock().lock();
        try {
            Set<TraceEntry> touched = Collections.newSetFromMap(new IdentityHashMap<>());
            for (SpanRecord span : spans) {
                touched.add(addSpan(span));
            }
            for (TraceEntry entry : touched) {
                entry.refreshSummary();
                offerToReservoirs(entry);
            }
            trimRecent();
            expireReservoirs();
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public List<TraceSummary> findTraces(TraceSearch search) {
        lock.readLock().lock();
        try {
            return retained.values().stream()
                    .map(TraceEntry::summary)
                    .filter(summary -> matches(summary, search))
                    .sorted(Comparator.comparing(TraceSummary::start).reversed())
                    .limit(search.limit())
                    .toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<TraceDetail> findTrace(String traceId) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(retained.get(traceId)).map(TraceEntry::detail);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Spans dropped because a trace reached {@code optic.traces.max-spans-per-trace} (or were duplicates). */
    public long droppedSpans() {
        return droppedSpans.sum();
    }

    public int traceCount() {
        lock.readLock().lock();
        try {
            return retained.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    private TraceEntry addSpan(SpanRecord span) {
        TraceEntry entry = retained.get(span.traceId());
        if (entry == null) {
            entry = new TraceEntry(span, limits.maxSpansPerTrace());
            entry.inRecent = true;
            retained.put(span.traceId(), entry);
            recent.put(span.traceId(), entry);
        } else if (!entry.add(span)) {
            droppedSpans.increment();
        }
        return entry;
    }

    private void offerToReservoirs(TraceEntry entry) {
        TraceSummary summary = entry.summary();
        if (summary.isError() && !entry.inErrors && limits.keepErrors() > 0) {
            entry.inErrors = true;
            errors.put(summary.traceId(), entry);
            if (errors.size() > limits.keepErrors()) {
                release(removeEldest(errors), e -> e.inErrors = false);
            }
        }
        if (!entry.inSlowest && limits.keepSlowest() > 0) {
            offerToSlowest(entry);
        }
    }

    private void offerToSlowest(TraceEntry entry) {
        if (slowest.size() < limits.keepSlowest()) {
            entry.inSlowest = true;
            slowest.add(entry);
            return;
        }
        TraceEntry fastest = slowest.stream()
                .min(Comparator.comparing(e -> e.summary().duration()))
                .orElseThrow();
        if (entry.summary().duration().compareTo(fastest.summary().duration()) > 0) {
            slowest.remove(fastest);
            release(fastest, e -> e.inSlowest = false);
            entry.inSlowest = true;
            slowest.add(entry);
        }
    }

    private void trimRecent() {
        while (recent.size() > limits.maxTraces()) {
            release(removeEldest(recent), e -> e.inRecent = false);
        }
    }

    private void expireReservoirs() {
        Instant oldest = clock.instant().minus(limits.reservoirRetention());
        for (Iterator<TraceEntry> it = errors.values().iterator(); it.hasNext(); ) {
            TraceEntry entry = it.next();
            if (entry.summary().start().isBefore(oldest)) {
                it.remove();
                release(entry, e -> e.inErrors = false);
            }
        }
        for (Iterator<TraceEntry> it = slowest.iterator(); it.hasNext(); ) {
            TraceEntry entry = it.next();
            if (entry.summary().start().isBefore(oldest)) {
                it.remove();
                release(entry, e -> e.inSlowest = false);
            }
        }
    }

    private void release(TraceEntry entry, Consumer<TraceEntry> clearMembership) {
        clearMembership.accept(entry);
        if (!entry.isRetained()) {
            retained.remove(entry.summary().traceId());
        }
    }

    private static TraceEntry removeEldest(LinkedHashMap<String, TraceEntry> map) {
        Iterator<TraceEntry> it = map.values().iterator();
        TraceEntry eldest = it.next();
        it.remove();
        return eldest;
    }

    private static boolean matches(TraceSummary summary, TraceSearch search) {
        return summary.requests().stream().anyMatch(request -> matches(request, search))
                && !summary.start().isBefore(search.from())
                && summary.start().isBefore(search.to())
                && (search.minDuration() == null || summary.duration().compareTo(search.minDuration()) >= 0)
                && (!search.errorsOnly() || summary.isError());
    }

    private static boolean matches(TraceSummary.Request request, TraceSearch search) {
        return search.instances().matches(request.instance())
                && (search.route() == null || search.route().equals(request.route()));
    }

    /**
     * Capacity limits.
     *
     * @param maxTraces most recent traces kept
     * @param maxSpansPerTrace spans kept per trace and application
     * @param keepErrors most recent error traces kept beyond {@code maxTraces}
     * @param keepSlowest slowest traces kept beyond {@code maxTraces}
     * @param reservoirRetention how long error and slow traces are kept
     */
    public record Limits(
            int maxTraces, int maxSpansPerTrace, int keepErrors, int keepSlowest, Duration reservoirRetention) {

        public Limits {
            if (maxTraces < 1 || maxSpansPerTrace < 1 || keepErrors < 0 || keepSlowest < 0) {
                throw new IllegalArgumentException("Trace limits must be positive");
            }
        }

        public static Limits defaults() {
            return new Limits(1000, 200, 200, 50, Duration.ofHours(1));
        }
    }
}
