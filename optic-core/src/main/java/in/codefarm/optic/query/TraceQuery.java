package in.codefarm.optic.query;

import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.LogSearch;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.TraceDetail;
import in.codefarm.optic.store.spi.TraceSearch;
import in.codefarm.optic.store.spi.TraceStore;
import in.codefarm.optic.store.spi.TraceSummary;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
        InstanceFilter filter = scope.toFilter();
        var search = new TraceSearch(filter, range.from(), range.to(), null, null, false, ROUTE_SAMPLE);
        return traces.findTraces(search).stream()
                .flatMap(summary -> summary.requests().stream())
                .filter(request -> filter.matches(request.instance()))
                .map(TraceSummary.Request::route)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new))
                .stream()
                .toList();
    }

    public Optional<TraceView> detail(String traceId) {
        return traces.findTrace(traceId)
                .map(ClockAlignment::align)
                .map(detail -> new TraceView(
                        TraceRow.of(detail.summary()),
                        waterfall(detail),
                        RequestPathBuilder.build(detail),
                        SpanTree.of(detail.spans()).roots().stream().anyMatch(root -> root.parentSpanId() != null),
                        logsOf(traceId)));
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
        SpanTree tree = SpanTree.of(detail.spans());
        var traceStart = detail.summary().start();
        long total = Math.max(1, detail.summary().duration().toNanos());
        List<WaterfallSpan> result = new ArrayList<>(detail.spans().size());
        for (SpanRecord root : tree.roots()) {
            visit(root, 0, tree, traceStart, total, result);
        }
        return result;
    }

    private static void visit(
            SpanRecord span,
            int depth,
            SpanTree tree,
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
        for (SpanRecord child : tree.childrenOf(span)) {
            visit(child, depth + 1, tree, traceStart, totalNanos, result);
        }
    }
}
