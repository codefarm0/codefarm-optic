package in.codefarm.optic.collect.buffer;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.log;
import static in.codefarm.optic.testing.Fixtures.span;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.store.memory.InMemoryInstanceRegistry;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.LogSearch;
import in.codefarm.optic.store.spi.TraceStore;
import in.codefarm.optic.testing.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SignalFlusherTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(15));
    private final SignalBuffer buffer = new SignalBuffer(100, 100, 100);
    private final InMemoryMetricStore metrics =
            new InMemoryMetricStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 100);
    private final InMemoryTraceStore traces = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());
    private final InMemoryLogStore logs = new InMemoryLogStore(100);
    private final InMemoryInstanceRegistry instances = new InMemoryInstanceRegistry(clock);
    private final InstanceIdentity identity = new InstanceIdentity("shop", "host-a", "1.0", T0);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void aggregatesHttpSignalsIntoBucketsPerEndpointAndTime() {
        SignalFlusher flusher = flusher(traces);
        buffer.offer(new HttpSignal(GET_ORDERS, 10_000_000, 200, null, T0.toEpochMilli()));
        buffer.offer(new HttpSignal(
                GET_ORDERS, 30_000_000, 404, null, T0.plusSeconds(5).toEpochMilli()));
        buffer.offer(new HttpSignal(
                GET_ORDERS,
                900_000_000,
                500,
                "TimeoutException",
                T0.plusSeconds(12).toEpochMilli()));

        flusher.flush();

        List<HttpBucket> buckets = metrics.queryHttp(new HttpQuery(InstanceFilter.all(), T0, T0.plusSeconds(20), null));
        assertThat(buckets).hasSize(2);
        HttpBucket first = buckets.stream()
                .filter(b -> b.bucketStart().equals(T0))
                .findFirst()
                .orElseThrow();
        assertThat(first.count()).isEqualTo(2);
        assertThat(first.clientErrors()).isEqualTo(1);
        assertThat(first.latency().totalCount()).isEqualTo(2);
        HttpBucket second = buckets.stream()
                .filter(b -> !b.bucketStart().equals(T0))
                .findFirst()
                .orElseThrow();
        assertThat(second.serverErrors()).isEqualTo(1);
        assertThat(second.exceptions()).isEqualTo(Map.of("TimeoutException", 1L));
    }

    @Test
    void partialBucketsFromConsecutiveFlushesAreMerged() {
        SignalFlusher flusher = flusher(traces);
        buffer.offer(new HttpSignal(GET_ORDERS, 1_000_000, 200, null, T0.toEpochMilli()));
        flusher.flush();
        buffer.offer(new HttpSignal(
                GET_ORDERS, 1_000_000, 200, null, T0.plusSeconds(1).toEpochMilli()));
        flusher.flush();

        assertThat(metrics.queryHttp(new HttpQuery(InstanceFilter.all(), T0, T0.plusSeconds(10), null)))
                .singleElement()
                .extracting(HttpBucket::count)
                .isEqualTo(2L);
    }

    @Test
    void writesSpansLogsRunsHooksAndHeartbeats() {
        List<String> hookCalls = new java.util.ArrayList<>();
        SignalFlusher flusher = new SignalFlusher(
                buffer,
                stores(traces),
                identity,
                clock,
                settings(),
                List.of((now, id) -> hookCalls.add(id.key())),
                registry);
        buffer.offer(new SpanSignal(span("t1", "s1", null, T0, 10)));
        buffer.offer(new LogSignal(log(T0, LogLevel.INFO, "hello", "t1")));

        flusher.flush();

        assertThat(traces.findTrace("t1")).isPresent();
        assertThat(logs.find(new LogSearch(InstanceFilter.all(), null, null, null, null, 10))
                        .records())
                .hasSize(1);
        assertThat(instances.activeInstances(Duration.ofMinutes(1))).hasSize(1);
        assertThat(hookCalls).containsExactly("shop@host-a:-1");
        assertThat(registry.get("optic.flush.duration").timer().count()).isEqualTo(1);
    }

    @Test
    void storeFailureIsCountedAndDoesNotStopOtherStores() {
        TraceStore failing = new TraceStore() {
            @Override
            public void write(List<in.codefarm.optic.model.SpanRecord> spans) {
                throw new IllegalStateException("boom");
            }

            @Override
            public List<in.codefarm.optic.store.spi.TraceSummary> findTraces(
                    in.codefarm.optic.store.spi.TraceSearch search) {
                return List.of();
            }

            @Override
            public java.util.Optional<in.codefarm.optic.store.spi.TraceDetail> findTrace(String traceId) {
                return java.util.Optional.empty();
            }
        };
        SignalFlusher flusher = flusher(failing);
        buffer.offer(new SpanSignal(span("t1", "s1", null, T0, 10)));
        buffer.offer(new LogSignal(log(T0, LogLevel.INFO, "still stored", null)));

        flusher.flush();

        assertThat(registry.get("optic.store.write.failures")
                        .tag("store", "traces")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(logs.size()).isEqualTo(1);
    }

    @Test
    void stopRunsFinalFlush() {
        SignalFlusher flusher = flusher(traces);
        flusher.start();
        buffer.offer(new LogSignal(log(T0, LogLevel.INFO, "last words", null)));

        flusher.stop();

        assertThat(flusher.isRunning()).isFalse();
        assertThat(logs.size()).isEqualTo(1);
    }

    private SignalFlusher flusher(TraceStore traceStore) {
        return new SignalFlusher(buffer, stores(traceStore), identity, clock, settings(), List.of(), registry);
    }

    private SignalStores stores(TraceStore traceStore) {
        return new SignalStores(metrics, traceStore, logs, instances);
    }

    private static SignalFlusher.Settings settings() {
        return new SignalFlusher.Settings(Duration.ofMinutes(10), Duration.ofSeconds(10));
    }
}
