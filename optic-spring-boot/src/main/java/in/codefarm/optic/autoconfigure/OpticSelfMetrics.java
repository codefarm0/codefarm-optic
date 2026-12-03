package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.collect.buffer.SignalType;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceStore;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/** Optic's own health metrics, tagged {@code optic.internal=true} (LLD §8.1). */
final class OpticSelfMetrics implements MeterBinder {

    private static final String INTERNAL = SignalFlusher.INTERNAL_TAG;

    private final SignalBuffer buffer;
    private final MetricStore metricStore;
    private final TraceStore traceStore;
    private final LogStore logStore;

    OpticSelfMetrics(SignalBuffer buffer, MetricStore metricStore, TraceStore traceStore, LogStore logStore) {
        this.buffer = buffer;
        this.metricStore = metricStore;
        this.traceStore = traceStore;
        this.logStore = logStore;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (SignalType type : SignalType.values()) {
            FunctionCounter.builder("optic.buffer.dropped", buffer, b -> b.dropped(type))
                    .description("Signals dropped because the Optic buffer was full")
                    .tag("signal", type.tagValue())
                    .tag(INTERNAL, "true")
                    .register(registry);
            Gauge.builder("optic.buffer.size", buffer, b -> b.size(type))
                    .description("Signals waiting in the Optic buffer")
                    .tag("signal", type.tagValue())
                    .tag(INTERNAL, "true")
                    .register(registry);
        }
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
        if (logStore instanceof InMemoryLogStore memory) {
            Gauge.builder("optic.store.logs", memory, InMemoryLogStore::size)
                    .tag(INTERNAL, "true")
                    .register(registry);
        }
    }
}
