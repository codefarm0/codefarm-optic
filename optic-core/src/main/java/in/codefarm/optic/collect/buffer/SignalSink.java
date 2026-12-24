package in.codefarm.optic.collect.buffer;

import java.time.Duration;

/** Where flushed batches go: the local stores or another Optic (LLD §20.3). Called by the flusher only. */
public interface SignalSink {

    /** Called when flushing starts, and again if it starts anew after {@link #prepareShutdown()}. */
    default void open() {}

    /**
     * Whether the previous batch is settled. While it isn't, signals stay in their bounded buffers. A sink that waits
     * for a retry makes its next attempt here when it is due.
     */
    boolean isReady();

    /** Takes over a batch. Only called after {@link #isReady()} returned {@code true}. */
    void accept(FlushBatch batch);

    /**
     * Announces the final flush.
     *
     * @return how long a flush that is still running may take before it is interrupted
     */
    Duration prepareShutdown();
}
