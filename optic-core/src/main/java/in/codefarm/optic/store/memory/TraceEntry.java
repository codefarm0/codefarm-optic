package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.SpanKind;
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
import java.util.Optional;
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

    /**
     * Adds a span; returns {@code false} if a span was dropped: this one (duplicate or span cap reached), or the one a
     * request root replaced at the cap.
     */
    boolean add(SpanRecord span) {
        if (spanIds.contains(span.spanId())) {
            return false;
        }
        boolean full = spans.size() >= maxSpans;
        if (full && !(isRequestRoot(span) && removeReplaceableSpan())) {
            return false;
        }
        spanIds.add(span.spanId());
        spans.add(span);
        return !full;
    }

    /** The root ends last, so at the cap it must still get in or the trace loses its name and route (LLD §19.6). */
    private static boolean isRequestRoot(SpanRecord span) {
        return span.parentSpanId() == null || span.kind() == SpanKind.SERVER;
    }

    /** Children end before their parents, so the earliest arrival is a leaf. Failed spans are the last to go. */
    private boolean removeReplaceableSpan() {
        Optional<SpanRecord> replaceable =
                spans.stream().filter(span -> !isRequestRoot(span)).min(Comparator.comparing(SpanRecord::isError));
        replaceable.ifPresent(span -> {
            spans.remove(span);
            spanIds.remove(span.spanId());
        });
        return replaceable.isPresent();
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
        return new TraceSummary(
                traceId,
                root.name(),
                root.attributes().get(HTTP_ROUTE_ATTRIBUTE),
                start,
                Duration.between(start, end),
                status(root),
                spans.size(),
                root.instance());
    }

    /** A failed component span is not a failed request: its caller may have handled the exception (LLD §19.6). */
    private SpanStatus status(SpanRecord root) {
        if (spans.stream().anyMatch(span -> span.isError() && !span.isComponent())) {
            return SpanStatus.ERROR;
        }
        // A component is only the root until the real one arrives.
        return root.isError() ? SpanStatus.UNSET : root.status();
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
