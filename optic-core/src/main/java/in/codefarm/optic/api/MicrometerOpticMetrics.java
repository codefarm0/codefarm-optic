package in.codefarm.optic.api;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

/** {@link OpticMetrics} backed by the application's {@link MeterRegistry}. */
public final class MicrometerOpticMetrics implements OpticMetrics {

    private final Supplier<MeterRegistry> registry;

    public MicrometerOpticMetrics(Supplier<MeterRegistry> registry) {
        this.registry = registry;
    }

    @Override
    public Counter counter(String name, String... tags) {
        return Counter.builder(name).tags(tags).tag(BUSINESS_TAG, "true").register(registry.get());
    }

    @Override
    public Timer timer(String name, String... tags) {
        return Timer.builder(name).tags(tags).tag(BUSINESS_TAG, "true").register(registry.get());
    }

    @Override
    public <T> void gauge(String name, T target, ToDoubleFunction<T> value, String... tags) {
        Gauge.builder(name, target, value)
                .tags(tags)
                .tag(BUSINESS_TAG, "true")
                .strongReference(true)
                .register(registry.get());
    }
}
