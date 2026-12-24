package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.collect.buffer.SignalType;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/** Optic's own health metrics, tagged {@code optic.internal=true} (LLD §8.1). */
final class OpticSelfMetrics implements MeterBinder {

    private static final String INTERNAL = SignalFlusher.INTERNAL_TAG;

    private final SignalBuffer buffer;

    OpticSelfMetrics(SignalBuffer buffer) {
        this.buffer = buffer;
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
    }
}
