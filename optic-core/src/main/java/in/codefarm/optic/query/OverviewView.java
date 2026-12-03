package in.codefarm.optic.query;

import java.util.List;

/**
 * Everything the overview page shows.
 *
 * @param range queried range
 * @param totals totals across all endpoints
 * @param series throughput, latency percentile and error rate series
 * @param busiest top endpoints by requests
 * @param slowest top endpoints by p95
 * @param failing top endpoints by server errors
 * @param topExceptions most frequent exception types across all endpoints
 * @param exceptionTotal number of requests that ended with an exception
 * @param endpointCount number of endpoints with traffic
 * @param instanceCount number of active instances
 */
public record OverviewView(
        TimeRange range,
        OverviewTotals totals,
        SeriesSet series,
        List<EndpointRow> busiest,
        List<EndpointRow> slowest,
        List<EndpointRow> failing,
        List<ExceptionCount> topExceptions,
        long exceptionTotal,
        int endpointCount,
        int instanceCount) {

    public OverviewView {
        busiest = List.copyOf(busiest);
        slowest = List.copyOf(slowest);
        topExceptions = List.copyOf(topExceptions);
        failing = List.copyOf(failing);
    }

    public boolean hasTraffic() {
        return totals.requests() > 0;
    }

    /** Whether an endpoint is among the slowest or failing ones, so the UI can highlight it. */
    public boolean isHot(EndpointRow row) {
        return failing.stream().anyMatch(hot -> hot.endpoint().equals(row.endpoint()))
                || (slowest.size() > 1 && slowest.getFirst().endpoint().equals(row.endpoint()));
    }

    /** Requests of the busiest endpoint, used to scale load bars. */
    public long maxEndpointRequests() {
        return busiest.stream().mapToLong(EndpointRow::requests).max().orElse(0);
    }
}
