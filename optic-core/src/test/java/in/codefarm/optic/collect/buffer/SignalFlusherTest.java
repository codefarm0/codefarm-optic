package in.codefarm.optic.collect.buffer;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.from;
import static in.codefarm.optic.testing.Fixtures.log;
import static in.codefarm.optic.testing.Fixtures.span;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.store.memory.InMemoryConnectionStore;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SignalFlusherTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(15));
    private final SignalBuffer buffer = new SignalBuffer(100, 100, 100);
    private final InMemoryMetricStore metrics =
            new InMemoryMetricStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 100);
    private final InMemoryConnectionStore connections =
            new InMemoryConnectionStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 10);
    private final InMemoryTraceStore traces = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());
    private final InMemoryLogStore logs = new InMemoryLogStore(100);
    private final InMemoryInstanceRegistry instances = new InMemoryInstanceRegistry(clock, Duration.ofHours(1));
    private final InstanceIdentity identity = new InstanceIdentity("shop", "host-a", "1.0", T0);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final List<FlushBatch> received = new ArrayList<>();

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
                sink(traces),
                identity,
                clock,
                settings(),
                List.of((now, id) -> {
                    hookCalls.add(id.key());
                    return List.of();
                }),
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
        return new SignalFlusher(buffer, sink(traceStore), identity, clock, settings(), List.of(), registry);
    }

    private SignalSink sink(TraceStore traceStore) {
        return new StoreSink(
                new SignalStores(metrics, traceStore, connections, logs, instances),
                List.of(this::drainReceived),
                registry);
    }

    private static SignalFlusher.Settings settings() {
        return new SignalFlusher.Settings(Duration.ofMinutes(10), Duration.ofSeconds(10));
    }

    private List<FlushBatch> drainReceived() {
        List<FlushBatch> batches = List.copyOf(received);
        received.clear();
        return batches;
    }

    @Test
    void storesBatchesReceivedFromOtherServices() {
        received.add(new FlushBatch(
                new InstanceInfo(PAYMENTS, null, clock.instant()),
                List.of(),
                List.of(),
                List.of(from(PAYMENTS, span("t9", "s1", null, T0, 10))),
                List.of()));

        flusher(traces).flush();

        assertThat(traces.findTrace("t9")).isPresent();
        assertThat(instances.activeInstances(Duration.ofMinutes(1)))
                .extracting(info -> info.id().application())
                .containsExactlyInAnyOrder("shop", "payments");
    }

    @Test
    void keepsSignalsWhileTheSinkIsBusyAndGivesUpOldHttpBuckets() {
        var sink = new SwitchableSink();
        var samples = new AtomicInteger();
        var flusher = new SignalFlusher(
                buffer,
                sink,
                identity,
                clock,
                settings(),
                List.of((now, id) -> {
                    samples.incrementAndGet();
                    return List.of();
                }),
                registry);
        buffer.offer(new HttpSignal(GET_ORDERS, 1_000_000, 200, null, T0.toEpochMilli()));
        buffer.offer(new SpanSignal(span("t1", "s1", null, T0, 10)));
        flusher.flush();
        clock.advance(Duration.ofMinutes(4));
        buffer.offer(new HttpSignal(GET_ORDERS, 1_000_000, 200, null, clock.millis()));
        clock.advance(Duration.ofMinutes(2));
        flusher.flush();

        assertThat(buffer.size(SignalType.SPAN)).isEqualTo(1);
        assertThat(samples).hasValue(0);
        assertThat(flusher.expiredBuckets()).isEqualTo(1);

        sink.ready = true;
        flusher.flush();

        assertThat(sink.batches).singleElement().satisfies(batch -> {
            assertThat(batch.http()).hasSize(1);
            assertThat(batch.spans()).hasSize(1);
        });
        assertThat(samples).hasValue(1);
    }

    private static final class SwitchableSink implements SignalSink {
        private final List<FlushBatch> batches = new ArrayList<>();
        private boolean ready;

        @Override
        public boolean isReady() {
            return ready;
        }

        @Override
        public void accept(FlushBatch batch) {
            batches.add(batch);
        }

        @Override
        public Duration prepareShutdown() {
            return Duration.ZERO;
        }
    }
}
