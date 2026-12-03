package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.spi.TraceDetail;
import in.codefarm.optic.store.spi.TraceSummary;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Spans of one trace plus its summary. Mutated only under the trace store's write lock. */
final class TraceEntry {

    static final String HTTP_ROUTE_ATTRIBUTE = "http.route";

    private final String traceId;
    private final int maxSpans;
    private final List<SpanRecord> spans = new ArrayList<>();
    private final Set<String> spanIds = new HashSet<>();
    private TraceSummary summary;
    boolean inRecent;
    boolean inErrors;
    boolean inSlowest;

    TraceEntry(SpanRecord first, int maxSpans) {
        this.traceId = first.traceId();
        this.maxSpans = maxSpans;
        add(first);
        this.summary = summarize();
    }

    /** Adds a span; returns {@code false} if it was dropped (duplicate or span cap reached). */
    boolean add(SpanRecord span) {
        if (spans.size() >= maxSpans || !spanIds.add(span.spanId())) {
            return false;
        }
        spans.add(span);
        return true;
    }

    void refreshSummary() {
        summary = summarize();
    }

    TraceSummary summary() {
        return summary;
    }

    TraceDetail detail() {
        List<SpanRecord> sorted = new ArrayList<>(spans);
        sorted.sort(Comparator.comparing(SpanRecord::start));
        return new TraceDetail(summary, sorted);
    }

    boolean isRetained() {
        return inRecent || inErrors || inSlowest;
    }

    private TraceSummary summarize() {
        SpanRecord root = findRoot();
        Instant start = spans.stream()
                .map(SpanRecord::start)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        Instant end = spans.stream()
                .map(SpanRecord::end)
                .max(Comparator.naturalOrder())
                .orElseThrow();
        SpanStatus status = spans.stream().anyMatch(SpanRecord::isError) ? SpanStatus.ERROR : root.status();
        return new TraceSummary(
                traceId,
                root.name(),
                root.attributes().get(HTTP_ROUTE_ATTRIBUTE),
                start,
                Duration.between(start, end),
                status,
                spans.size(),
                root.instance());
    }

    /** Root = span without parent, or whose parent is not in this trace; earliest start wins. */
    private SpanRecord findRoot() {
        return spans.stream()
                .filter(span -> span.parentSpanId() == null || !spanIds.contains(span.parentSpanId()))
                .min(Comparator.comparing(SpanRecord::start)
                        .thenComparing(SpanRecord::duration, Comparator.reverseOrder()))
                .orElse(spans.getFirst());
    }
}
