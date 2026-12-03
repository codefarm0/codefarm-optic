package in.codefarm.optic.collect.business;

import in.codefarm.optic.histogram.LatencyHistogram;
import io.micrometer.core.instrument.Meter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Exact latency histograms for timers Optic records itself (config-driven rules). Micrometer's timer histograms are
 * time-windowed, so deltas between flushes cannot be derived from them (see docs/DECISIONS.md D-008).
 */
public final class BusinessTimings {

    private final Map<Meter.Id, LatencyHistogram.Recorder> recorders = new ConcurrentHashMap<>();

    public void record(Meter.Id timer, long nanos) {
        recorders.computeIfAbsent(timer, id -> new LatencyHistogram.Recorder()).recordNanos(nanos);
    }

    /** Cumulative histogram of a timer, or {@code null} if Optic does not record it. */
    public @Nullable LatencyHistogram snapshot(Meter.Id timer) {
        LatencyHistogram.Recorder recorder = recorders.get(timer);
        return recorder == null ? null : recorder.snapshot();
    }
}
