package in.codefarm.optic.query;

import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.InstanceRegistry;
import in.codefarm.optic.store.spi.MetricStore;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Builds the overview page: totals, sparklines, top slow and top failing endpoints. */
public final class OverviewQuery {

    static final int TOP = 5;
    static final int BUSIEST = 8;
    static final Duration ACTIVE_INSTANCE_WINDOW = Duration.ofMinutes(1);

    private final MetricStore metrics;
    private final InstanceRegistry instances;

    public OverviewQuery(MetricStore metrics, InstanceRegistry instances) {
        this.metrics = metrics;
        this.instances = instances;
    }

    public OverviewView overview(TimeRange range, InstanceScope scope) {
        InstanceFilter filter = scope.toFilter();
        List<HttpBucket> buckets = metrics.queryHttp(new HttpQuery(filter, range.from(), range.to(), null));
        HttpStats total = HttpStats.of(buckets);
        List<EndpointRow> rows = rowsByEndpoint(buckets, range);
        return new OverviewView(
                range,
                new OverviewTotals(
                        total.requests(),
                        total.perSecond(range.lengthSeconds()),
                        total.p50(),
                        total.p95(),
                        total.p99(),
                        total.errorRate(),
                        total.clientErrors(),
                        total.serverErrors()),
                HttpSeries.of(range, buckets),
                rows.stream()
                        .sorted(EndpointSort.REQUESTS.comparator())
                        .limit(BUSIEST)
                        .toList(),
                rows.stream().sorted(EndpointSort.P95.comparator()).limit(TOP).toList(),
                rows.stream()
                        .filter(row -> row.serverErrors() > 0)
                        .sorted(Comparator.comparingLong(EndpointRow::serverErrors)
                                .reversed()
                                .thenComparing(row -> row.endpoint().label()))
                        .limit(TOP)
                        .toList(),
                ExceptionCount.top(total.exceptions(), TOP),
                total.exceptions().values().stream().mapToLong(Long::longValue).sum(),
                rows.size(),
                (int) instances.activeInstances(ACTIVE_INSTANCE_WINDOW).stream()
                        .filter(info -> filter.matches(info.id()))
                        .count());
    }

    static List<EndpointRow> rowsByEndpoint(List<HttpBucket> buckets, TimeRange range) {
        Map<ServiceEndpoint, List<HttpBucket>> byEndpoint = buckets.stream()
                .collect(Collectors.groupingBy(
                        bucket -> new ServiceEndpoint(bucket.instance().application(), bucket.endpoint())));
        return byEndpoint.entrySet().stream()
                .map(entry -> EndpointRow.of(
                        entry.getKey().service(), entry.getKey().endpoint(), HttpStats.of(entry.getValue()), range))
                .toList();
    }

    /** Two services may serve the same method and route. */
    private record ServiceEndpoint(String service, EndpointKey endpoint) {}
}
