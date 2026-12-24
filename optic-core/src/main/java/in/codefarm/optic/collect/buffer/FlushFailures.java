package in.codefarm.optic.collect.buffer;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs flush steps so that one failing step never stops the others: counts it and logs WARN once per minute. */
final class FlushFailures {

    private static final Logger log = LoggerFactory.getLogger(SignalFlusher.class);
    private static final long WARN_INTERVAL_MILLIS = 60_000;

    private final MeterRegistry registry;
    private final AtomicLong lastWarning = new AtomicLong(0);

    FlushFailures(MeterRegistry registry) {
        this.registry = registry;
    }

    void guard(String store, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            // Boundary: observability must never break the host application, whatever a store throws.
            Counter.builder("optic.store.write.failures")
                    .description("Failed Optic store writes")
                    .tag("store", store)
                    .tag(SignalFlusher.INTERNAL_TAG, "true")
                    .register(registry)
                    .increment();
            warn("Optic could not write to the " + store + " store; data was dropped", e);
        }
    }

    void warn(String message, RuntimeException e) {
        long now = System.currentTimeMillis();
        long last = lastWarning.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarning.compareAndSet(last, now)) {
            log.warn(message, e);
        }
    }
}
