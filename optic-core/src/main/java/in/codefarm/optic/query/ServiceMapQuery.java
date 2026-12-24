package in.codefarm.optic.query;

import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.histogram.Percentiles;
import in.codefarm.optic.model.ConnectionBucket;
import in.codefarm.optic.store.spi.ConnectionStore;
import in.codefarm.optic.store.spi.InstanceRegistry;
import in.codefarm.optic.store.spi.TraceStore;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** The service map: which services called each other (LLD §20.8a). */
public final class ServiceMapQuery {

    /** Traces may be evicted long before the counts; looking further back rarely finds one. */
    private static final int TRACE_ATTEMPTS = 20;

    private final ConnectionStore connections;
    private final InstanceRegistry registry;
    private final TraceStore traces;

    public ServiceMapQuery(ConnectionStore connections, InstanceRegistry registry, TraceStore traces) {
        this.connections = connections;
        this.registry = registry;
        this.traces = traces;
    }

    public ServiceMap map(TimeRange range) {
        Map<Pair, List<ConnectionBucket>> buckets = connections.find(range.from(), range.to()).stream()
                .collect(Collectors.groupingBy(
                        bucket -> new Pair(bucket.caller(), bucket.called()), TreeMap::new, Collectors.toList()));
        return new ServiceMap(
                buckets.entrySet().stream()
                        .map(entry -> connection(entry.getKey(), entry.getValue(), range))
                        .toList(),
                registry.activeInstances(InstanceQuery.KNOWN).stream()
                        .map(info -> info.id().application())
                        .collect(Collectors.toSet()));
    }

    /** Example traces of one connection. */
    public ConnectionTraces traces(ServiceConnection connection, TimeRange range) {
        List<ConnectionBucket> buckets = connections.find(range.from(), range.to()).stream()
                .filter(bucket -> connection.isBetween(bucket.caller(), bucket.called()))
                .toList();
        Comparator<ConnectionBucket> latestFirst =
                Comparator.comparing(ConnectionBucket::lastCall).reversed();
        Comparator<ConnectionBucket> slowestFirst = Comparator.comparingLong(
                        (ConnectionBucket bucket) -> bucket.latency().maxMicros())
                .reversed();
        return new ConnectionTraces(
                firstStored(buckets, latestFirst, ConnectionBucket::latestTrace),
                firstStored(buckets, latestFirst, ConnectionBucket::failedTrace),
                firstStored(buckets, slowestFirst, ConnectionBucket::slowestTrace));
    }

    private @Nullable String firstStored(
            List<ConnectionBucket> buckets,
            Comparator<ConnectionBucket> order,
            Function<ConnectionBucket, @Nullable String> traceId) {
        return buckets.stream()
                .sorted(order)
                .map(traceId)
                .filter(Objects::nonNull)
                .limit(TRACE_ATTEMPTS)
                .filter(id -> traces.findTrace(id).isPresent())
                .findFirst()
                .orElse(null);
    }

    private static ServiceConnection connection(Pair pair, List<ConnectionBucket> buckets, TimeRange range) {
        LatencyHistogram latency = buckets.stream()
                .map(ConnectionBucket::latency)
                .reduce(LatencyHistogram.empty(), LatencyHistogram::merge);
        long calls = buckets.stream().mapToLong(ConnectionBucket::count).sum();
        Instant lastCall = buckets.stream()
                .map(ConnectionBucket::lastCall)
                .max(Comparator.naturalOrder())
                .orElseThrow();
        return new ServiceConnection(
                pair.caller,
                pair.called,
                calls,
                buckets.stream().mapToLong(ConnectionBucket::errors).sum(),
                calls / range.lengthSeconds() * 60,
                Percentiles.value(latency, 0.5),
                Percentiles.value(latency, 0.95),
                lastCall.isBefore(range.to()) ? Duration.between(lastCall, range.to()) : Duration.ZERO);
    }

    private record Pair(String caller, String called) implements Comparable<Pair> {

        @Override
        public int compareTo(Pair other) {
            return Comparator.comparing(Pair::caller)
                    .thenComparing(Pair::called)
                    .compare(this, other);
        }
    }
}
