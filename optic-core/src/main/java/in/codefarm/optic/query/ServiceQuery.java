package in.codefarm.optic.query;

import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.InstanceRegistry;
import in.codefarm.optic.store.spi.MetricStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** The services page: every service that has reported within the retention (LLD §20.8). */
public final class ServiceQuery {

    private final MetricStore metrics;
    private final InstanceRegistry registry;
    private final Clock clock;

    public ServiceQuery(MetricStore metrics, InstanceRegistry registry, Clock clock) {
        this.metrics = metrics;
        this.registry = registry;
        this.clock = clock;
    }

    public List<ServiceRow> list(TimeRange range) {
        Map<String, List<HttpBucket>> buckets =
                metrics
                        .queryHttp(new HttpQuery(InstanceScope.all().toFilter(), range.from(), range.to(), null))
                        .stream()
                        .collect(Collectors.groupingBy(
                                bucket -> bucket.instance().application()));
        return registry.activeInstances(InstanceQuery.KNOWN).stream()
                .collect(Collectors.groupingBy(info -> info.id().application(), TreeMap::new, Collectors.toList()))
                .entrySet()
                .stream()
                .map(entry -> row(
                        entry.getKey(),
                        entry.getValue(),
                        HttpStats.of(buckets.getOrDefault(entry.getKey(), List.of())),
                        range))
                .toList();
    }

    private ServiceRow row(String name, List<InstanceInfo> instances, HttpStats stats, TimeRange range) {
        Instant now = clock.instant();
        Duration silence = instances.stream()
                .map(info -> Duration.between(info.lastHeartbeat(), now))
                .min(Comparator.naturalOrder())
                .orElseThrow();
        int active = (int) instances.stream()
                .filter(info -> InstanceQuery.isActive(info, now))
                .count();
        return new ServiceRow(
                name,
                stats.requests(),
                stats.perSecond(range.lengthSeconds()) * 60,
                stats.p95(),
                stats.errorRate(),
                stats.serverErrors(),
                active,
                silence);
    }
}
