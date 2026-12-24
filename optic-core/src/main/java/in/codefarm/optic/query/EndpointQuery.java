package in.codefarm.optic.query;

import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.Outcome;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceSearch;
import in.codefarm.optic.store.spi.TraceStore;
import in.codefarm.optic.store.spi.TraceSummary;
import java.util.Comparator;
import java.util.List;

/** Endpoints table and endpoint detail page. */
public final class EndpointQuery {

    static final int TOP_EXCEPTIONS = 5;
    static final int SLOWEST_TRACES = 10;
    private static final int TRACE_CANDIDATES = 500;

    private final MetricStore metrics;
    private final TraceStore traces;

    public EndpointQuery(MetricStore metrics, TraceStore traces) {
        this.metrics = metrics;
        this.traces = traces;
    }

    public List<EndpointRow> list(TimeRange range, InstanceScope scope, EndpointSort sort) {
        InstanceFilter filter = scope.toFilter();
        List<HttpBucket> buckets = metrics.queryHttp(new HttpQuery(filter, range.from(), range.to(), null));
        return OverviewQuery.rowsByEndpoint(buckets, range).stream()
                .sorted(sort.comparator())
                .toList();
    }

    public EndpointDetailView detail(EndpointKey endpoint, TimeRange range, InstanceScope scope) {
        InstanceFilter filter = scope.toFilter();
        List<HttpBucket> buckets = metrics.queryHttp(new HttpQuery(filter, range.from(), range.to(), endpoint));
        HttpStats stats = HttpStats.of(buckets);
        return new EndpointDetailView(
                range,
                EndpointRow.of(scope.service(), endpoint, stats, range),
                HttpSeries.of(range, buckets),
                outcomes(stats),
                ExceptionCount.top(stats.exceptions(), TOP_EXCEPTIONS),
                slowestTraces(endpoint, range, filter));
    }

    private static List<OutcomeCount> outcomes(HttpStats stats) {
        long total = stats.requests();
        long success = total - stats.clientErrors() - stats.serverErrors();
        return List.of(
                outcome(Outcome.SUCCESS, success, total),
                outcome(Outcome.CLIENT_ERROR, stats.clientErrors(), total),
                outcome(Outcome.SERVER_ERROR, stats.serverErrors(), total));
    }

    private static OutcomeCount outcome(Outcome outcome, long count, long total) {
        return new OutcomeCount(outcome, count, total == 0 ? 0 : (double) count / total);
    }

    private List<TraceRef> slowestTraces(EndpointKey endpoint, TimeRange range, InstanceFilter filter) {
        var search = new TraceSearch(filter, range.from(), range.to(), endpoint.route(), null, false, TRACE_CANDIDATES);
        return traces.findTraces(search).stream()
                .sorted(Comparator.comparing(TraceSummary::duration).reversed())
                .limit(SLOWEST_TRACES)
                .map(trace -> new TraceRef(trace.traceId(), trace.start(), trace.duration(), trace.isError()))
                .toList();
    }
}
