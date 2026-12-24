package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.store.memory.InMemoryConnectionStore;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.store.spi.ConnectionStore;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceStore;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/** Fill level and losses of the in-memory stores, tagged {@code optic.internal=true}. */
final class OpticStoreMetrics implements MeterBinder {

    private static final String INTERNAL = SignalFlusher.INTERNAL_TAG;

    private final MetricStore metricStore;
    private final TraceStore traceStore;
    private final ConnectionStore connectionStore;
    private final LogStore logStore;

    OpticStoreMetrics(
            MetricStore metricStore, TraceStore traceStore, ConnectionStore connectionStore, LogStore logStore) {
        this.metricStore = metricStore;
        this.traceStore = traceStore;
        this.connectionStore = connectionStore;
        this.logStore = logStore;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        if (metricStore instanceof InMemoryMetricStore memory) {
            FunctionCounter.builder("optic.store.series.dropped", memory, InMemoryMetricStore::droppedSeries)
                    .description("Metric series rejected because optic.metrics.max-series was reached")
                    .tag(INTERNAL, "true")
                    .register(registry);
            Gauge.builder("optic.store.series", memory, InMemoryMetricStore::seriesCount)
                    .tag(INTERNAL, "true")
                    .register(registry);
        }
        if (traceStore instanceof InMemoryTraceStore memory) {
            Gauge.builder("optic.store.traces", memory, InMemoryTraceStore::traceCount)
                    .tag(INTERNAL, "true")
                    .register(registry);
            FunctionCounter.builder("optic.store.spans.dropped", memory, InMemoryTraceStore::droppedSpans)
                    .tag(INTERNAL, "true")
                    .register(registry);
        }
        if (connectionStore instanceof InMemoryConnectionStore memory) {
            Gauge.builder("optic.store.connections", memory, InMemoryConnectionStore::connectionCount)
                    .tag(INTERNAL, "true")
                    .register(registry);
            FunctionCounter.builder("optic.store.connections.dropped", memory, InMemoryConnectionStore::droppedCalls)
                    .description("Calls between services not counted because optic.metrics.max-connections was reached")
                    .tag(INTERNAL, "true")
                    .register(registry);
        }
        if (logStore instanceof InMemoryLogStore memory) {
            Gauge.builder("optic.store.logs", memory, InMemoryLogStore::size)
                    .tag(INTERNAL, "true")
                    .register(registry);
        }
    }
}
