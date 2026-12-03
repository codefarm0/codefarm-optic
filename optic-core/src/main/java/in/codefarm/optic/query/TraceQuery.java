package in.codefarm.optic.query;

import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.LogSearch;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.TraceDetail;
import in.codefarm.optic.store.spi.TraceSearch;
import in.codefarm.optic.store.spi.TraceStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Trace list and trace detail with waterfall geometry and correlated logs. */
public final class TraceQuery {

    static final int LOGS_PER_TRACE = 200;
    private static final double MIN_WIDTH_PERCENT = 0.5;
    private static final int ROUTE_SAMPLE = 1000;

    private final TraceStore traces;
    private final LogStore logs;

    public TraceQuery(TraceStore traces, LogStore logs) {
        this.traces = traces;
        this.logs = logs;
    }

    public List<TraceRow> search(TraceCriteria criteria) {
        var search = new TraceSearch(
                criteria.scope().toFilter(),
                criteria.range().from(),
                criteria.range().to(),
                criteria.route(),
                criteria.minDuration(),
                criteria.errorsOnly(),
                criteria.limit());
        return traces.findTraces(search).stream().map(TraceRow::of).toList();
    }

    /** Routes seen in stored traces, for the route filter. */
    public List<String> routes(TimeRange range, InstanceScope scope) {
        var search = new TraceSearch(scope.toFilter(), range.from(), range.to(), null, null, false, ROUTE_SAMPLE);
        return traces.findTraces(search).stream()
                .map(summary -> summary.route())
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new))
                .stream()
                .toList();
    }

    public Optional<TraceView> detail(String traceId) {
        return traces.findTrace(traceId)
                .map(detail -> new TraceView(TraceRow.of(detail.summary()), waterfall(detail), logsOf(traceId)));
    }

    private List<LogLine> logsOf(String traceId) {
        List<LogRecord> newestFirst = logs.find(
                        new LogSearch(InstanceFilter.all(), null, null, traceId, null, LOGS_PER_TRACE))
                .records();
        List<LogLine> oldestFirst = new ArrayList<>(newestFirst.size());
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            oldestFirst.add(LogLine.of(newestFirst.get(i)));
        }
        return oldestFirst;
    }

    static List<WaterfallSpan> waterfall(TraceDetail detail) {
        List<SpanRecord> spans = detail.spans();
        Set<String> ids = new HashSet<>();
        spans.forEach(span -> ids.add(span.spanId()));
        Map<String, List<SpanRecord>> children = new HashMap<>();
        List<SpanRecord> roots = new ArrayList<>();
        for (SpanRecord span : spans) {
            if (span.parentSpanId() == null || !ids.contains(span.parentSpanId())) {
                roots.add(span);
            } else {
                children.computeIfAbsent(span.parentSpanId(), id -> new ArrayList<>())
                        .add(span);
            }
        }
        var traceStart = detail.summary().start();
        long total = Math.max(1, detail.summary().duration().toNanos());
        List<WaterfallSpan> result = new ArrayList<>(spans.size());
        Comparator<SpanRecord> byStart = Comparator.comparing(SpanRecord::start);
        roots.sort(byStart);
        for (SpanRecord root : roots) {
            visit(root, 0, children, byStart, traceStart, total, result);
        }
        return result;
    }

    private static void visit(
            SpanRecord span,
            int depth,
            Map<String, List<SpanRecord>> children,
            Comparator<SpanRecord> byStart,
            Instant traceStart,
            long totalNanos,
            List<WaterfallSpan> result) {
        double offset = Duration.between(traceStart, span.start()).toNanos() * 100.0 / totalNanos;
        double width = Math.max(MIN_WIDTH_PERCENT, span.duration().toNanos() * 100.0 / totalNanos);
        double clampedOffset = Math.min(Math.max(0, offset), 100 - MIN_WIDTH_PERCENT);
        result.add(new WaterfallSpan(
                span.spanId(),
                span.parentSpanId(),
                span.name(),
                span.kind(),
                depth,
                span.start(),
                span.duration(),
                clampedOffset,
                Math.min(width, 100 - clampedOffset),
                span.isError(),
                span.errorType(),
                span.errorMessage(),
                span.attributes()));
        List<SpanRecord> kids = children.getOrDefault(span.spanId(), List.of()).stream()
                .sorted(byStart)
                .toList();
        for (SpanRecord child : kids) {
            visit(child, depth + 1, children, byStart, traceStart, totalNanos, result);
        }
    }
}
