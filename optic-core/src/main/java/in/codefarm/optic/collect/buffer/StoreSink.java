package in.codefarm.optic.collect.buffer;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;

/**
 * Writes batches to the local stores: this instance's own and the ones received from others. Both on the flusher
 * thread, because stores expect a single writer.
 */
public final class StoreSink implements SignalSink {

    private static final Duration PATIENCE = Duration.ofSeconds(5);

    private final SignalStores stores;
    private final List<BatchSource> received;
    private final FlushFailures failures;

    public StoreSink(SignalStores stores, List<BatchSource> received, MeterRegistry registry) {
        this.stores = stores;
        this.received = List.copyOf(received);
        this.failures = new FlushFailures(registry);
    }

    @Override
    public boolean isReady() {
        return true;
    }

    @Override
    public void accept(FlushBatch batch) {
        write(batch);
        received.forEach(source -> source.drain().forEach(this::write));
    }

    @Override
    public Duration prepareShutdown() {
        return PATIENCE;
    }

    private void write(FlushBatch batch) {
        if (!batch.http().isEmpty()) {
            failures.guard("metrics", () -> stores.metrics().writeHttp(batch.http()));
        }
        if (!batch.business().isEmpty()) {
            failures.guard("business", () -> stores.metrics().writeBusiness(batch.business()));
        }
        if (!batch.spans().isEmpty()) {
            failures.guard("traces", () -> stores.traces().write(batch.spans()));
            failures.guard("connections", () -> stores.connections().write(batch.spans()));
        }
        if (!batch.logs().isEmpty()) {
            failures.guard("logs", () -> stores.logs().write(batch.logs()));
        }
        failures.guard("instances", () -> stores.instances().heartbeat(batch.instance()));
    }
}
