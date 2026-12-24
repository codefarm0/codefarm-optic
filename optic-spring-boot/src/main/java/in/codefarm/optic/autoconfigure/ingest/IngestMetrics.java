package in.codefarm.optic.autoconfigure.ingest;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.concurrent.atomic.LongAdder;

/** Counts what other services send, tagged {@code optic.internal=true}. */
public final class IngestMetrics implements MeterBinder {

    private final LongAdder accepted = new LongAdder();
    private final LongAdder refused = new LongAdder();
    private final LongAdder rejectedRecords = new LongAdder();

    void accepted(int rejected) {
        accepted.increment();
        rejectedRecords.add(rejected);
    }

    void refused() {
        refused.increment();
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        FunctionCounter.builder("optic.ingest.batches", accepted, LongAdder::sum)
                .description("Batches received from other services")
                .tag("outcome", "accepted")
                .tag(SignalFlusher.INTERNAL_TAG, "true")
                .register(registry);
        FunctionCounter.builder("optic.ingest.batches", refused, LongAdder::sum)
                .description("Batches received from other services")
                .tag("outcome", "refused")
                .tag(SignalFlusher.INTERNAL_TAG, "true")
                .register(registry);
        FunctionCounter.builder("optic.ingest.records.rejected", rejectedRecords, LongAdder::sum)
                .description("Received records left out because of invalid values or times")
                .tag(SignalFlusher.INTERNAL_TAG, "true")
                .register(registry);
    }
}
