package in.codefarm.optic.store.memory;

import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.model.ConnectionBucket;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.store.memory.PendingCalls.Call;
import in.codefarm.optic.store.spi.ConnectionStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded in-memory {@link ConnectionStore}: one {@link BucketRing} per connection. */
public final class InMemoryConnectionStore implements ConnectionStore {

    /** OpenTelemetry holds spans for up to 5s and both sides flush every few seconds; the rest is reserve. */
    static final Duration PATIENCE = Duration.ofSeconds(30);

    static final int MAX_PENDING = 20_000;

    private static final Logger log = LoggerFactory.getLogger(InMemoryConnectionStore.class);
    private static final Duration WARN_INTERVAL = Duration.ofMinutes(1);
    /** Stands for "several services", for example behind a gateway or on localhost. */
    private static final String AMBIGUOUS = "";

    private final Clock clock;
    private final Duration resolution;
    private final Duration retention;
    private final int maxConnections;
    private final PendingCalls pending = new PendingCalls(PATIENCE, MAX_PENDING);
    private final Map<Connection, Series> connections = new HashMap<>();
    private final Map<Route, String> servicesByHost = new HashMap<>();
    private long droppedCalls;
    private Instant lastWarning = Instant.MIN;

    public InMemoryConnectionStore(Clock clock, Duration resolution, Duration retention, int maxConnections) {
        if (resolution.toSeconds() < 1 || retention.compareTo(resolution) < 0 || maxConnections < 1) {
            throw new IllegalArgumentException(
                    "Require resolution >= 1s, retention >= resolution, maxConnections >= 1");
        }
        this.clock = clock;
        this.resolution = resolution;
        this.retention = retention;
        this.maxConnections = maxConnections;
    }

    @Override
    public synchronized void write(List<SpanRecord> spans) {
        pending.add(spans, clock.instant()).forEach(this::count);
    }

    @Override
    public synchronized List<ConnectionBucket> find(Instant from, Instant to) {
        // Calls nobody answers must show up even if no further spans arrive.
        write(List.of());
        Instant oldest = clock.instant().minus(retention);
        Instant start = from.isAfter(oldest) ? from : oldest;
        List<ConnectionBucket> result = new ArrayList<>();
        connections.values().forEach(series -> result.addAll(series.buckets.read(start, to)));
        return result;
    }

    public synchronized int connectionCount() {
        return connections.size();
    }

    /** Calls not counted because {@code optic.metrics.max-connections} was reached. */
    public synchronized long droppedCalls() {
        return droppedCalls;
    }

    private void count(Call call) {
        String called = calledService(call);
        if (called.equals(call.caller()) || call.end().isBefore(clock.instant().minus(retention))) {
            return;
        }
        Series series = seriesFor(new Connection(call.caller(), called));
        if (series == null) {
            droppedCalls++;
            return;
        }
        long micros = call.duration().toNanos() / 1000;
        long seconds = resolution.toSeconds();
        Instant start = Instant.ofEpochSecond(Math.floorDiv(call.end().getEpochSecond(), seconds) * seconds);
        series.buckets.write(new ConnectionBucket(
                call.caller(),
                called,
                start,
                1,
                call.error() ? 1 : 0,
                LatencyHistogram.singleBucket(1, micros, micros),
                call.end(),
                call.traceId(),
                call.error() ? call.traceId() : null,
                call.traceId()));
        if (call.end().isAfter(series.lastCall)) {
            series.lastCall = call.end();
        }
    }

    /**
     * The application that answered. DECISION: a call without an answer counts for the service this caller reached at the
     * same host before, so that a service that is down shows as failing and not as an unknown host.
     */
    private String calledService(Call call) {
        var route = new Route(call.caller(), call.host());
        String answeredBy = call.answeredBy();
        if (answeredBy == null) {
            String known = servicesByHost.getOrDefault(route, AMBIGUOUS);
            return known.equals(AMBIGUOUS) ? call.host() : known;
        }
        String known = servicesByHost.get(route);
        if (known != null && !known.equals(answeredBy)) {
            servicesByHost.put(route, AMBIGUOUS);
        } else if (known == null && servicesByHost.size() < maxConnections) {
            servicesByHost.put(route, answeredBy);
        }
        return answeredBy;
    }

    private @Nullable Series seriesFor(Connection connection) {
        Series existing = connections.get(connection);
        if (existing != null) {
            return existing;
        }
        Instant now = clock.instant();
        if (connections.size() >= maxConnections) {
            connections.values().removeIf(series -> series.lastCall.isBefore(now.minus(retention)));
        }
        if (connections.size() >= maxConnections) {
            warnDropped(now);
            return null;
        }
        var series = new Series(new BucketRing<>(
                Math.toIntExact(retention.toSeconds() / resolution.toSeconds()),
                resolution,
                ConnectionBucket::bucketStart,
                ConnectionBucket::merge));
        connections.put(connection, series);
        return series;
    }

    private void warnDropped(Instant now) {
        if (now.isAfter(lastWarning.equals(Instant.MIN) ? lastWarning : lastWarning.plus(WARN_INTERVAL))) {
            lastWarning = now;
            log.warn(
                    "Optic connection limit ({}) reached; calls between further services are not counted. Raise"
                            + " optic.metrics.max-connections.",
                    maxConnections);
        }
    }

    private record Connection(String caller, String called) {}

    private record Route(String caller, String host) {}

    private static final class Series {

        private final BucketRing<ConnectionBucket> buckets;
        private Instant lastCall = Instant.MIN;

        private Series(BucketRing<ConnectionBucket> buckets) {
            this.buckets = buckets;
        }
    }
}
