package in.codefarm.optic.query;

import java.util.List;

/**
 * Everything the endpoint detail page shows.
 *
 * @param range queried range
 * @param summary RED numbers
 * @param series throughput, latency percentile and error rate series
 * @param outcomes request count per outcome
 * @param topExceptions most frequent exception types
 * @param slowestTraces slowest stored traces of this endpoint
 */
public record EndpointDetailView(
        TimeRange range,
        EndpointRow summary,
        SeriesSet series,
        List<OutcomeCount> outcomes,
        List<ExceptionCount> topExceptions,
        List<TraceRef> slowestTraces) {

    public EndpointDetailView {
        outcomes = List.copyOf(outcomes);
        topExceptions = List.copyOf(topExceptions);
        slowestTraces = List.copyOf(slowestTraces);
    }
}
