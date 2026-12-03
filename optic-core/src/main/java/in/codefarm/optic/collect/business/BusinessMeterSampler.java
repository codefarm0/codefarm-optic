package in.codefarm.optic.collect.business;

import in.codefarm.optic.api.OpticMetrics;
import in.codefarm.optic.collect.buffer.FlushHook;
import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.store.spi.MetricStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.FunctionTimer;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Samples every meter tagged {@code optic.business=true} on each flush and writes {@link BusinessSample}s for the
 * current time bucket (LLD §8.5): counter deltas, gauge last values, timer counts with latency histograms. Runs only
 * on the flusher thread, so its state needs no locking.
 */
public final class BusinessMeterSampler implements FlushHook {

    private final Supplier<MeterRegistry> registry;
    private final MetricStore store;
    private final BusinessTimings timings;
    private final long resolutionMillis;
    private Map<Meter.Id, Previous> previous = new HashMap<>();

    public BusinessMeterSampler(
            Supplier<MeterRegistry> registry, MetricStore store, BusinessTimings timings, Duration resolution) {
        this.registry = registry;
        this.store = store;
        this.timings = timings;
        this.resolutionMillis = resolution.toMillis();
    }

    @Override
    public void onFlush(Instant now, InstanceId instance) {
        Instant bucketStart =
                Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), resolutionMillis) * resolutionMillis);
        Map<Meter.Id, Previous> current = new HashMap<>();
        List<BusinessSample> samples = new ArrayList<>();
        for (Meter meter : registry.get().getMeters()) {
            if (!"true".equals(meter.getId().getTag(OpticMetrics.BUSINESS_TAG))) {
                continue;
            }
            BusinessSample sample = sample(meter, instance, bucketStart, current);
            if (sample != null) {
                samples.add(sample);
            }
        }
        previous = current;
        if (!samples.isEmpty()) {
            store.writeBusiness(samples);
        }
    }

    private @Nullable BusinessSample sample(
            Meter meter, InstanceId instance, Instant bucketStart, Map<Meter.Id, Previous> current) {
        Meter.Id id = meter.getId();
        Previous before = previous.get(id);
        return switch (meter) {
            case Counter counter -> counterSample(id, counter.count(), before, instance, bucketStart, current);
            case FunctionCounter counter -> counterSample(id, counter.count(), before, instance, bucketStart, current);
            case Gauge gauge -> gaugeSample(id, gauge.value(), instance, bucketStart);
            case Timer timer ->
                timerSample(
                        id,
                        timer.count(),
                        timer.totalTime(TimeUnit.MICROSECONDS),
                        timer.max(TimeUnit.MICROSECONDS),
                        before,
                        instance,
                        bucketStart,
                        current);
            case FunctionTimer timer ->
                timerSample(
                        id,
                        (long) timer.count(),
                        timer.totalTime(TimeUnit.MICROSECONDS),
                        0,
                        before,
                        instance,
                        bucketStart,
                        current);
            default -> null;
        };
    }

    private @Nullable BusinessSample counterSample(
            Meter.Id id,
            double cumulative,
            @Nullable Previous before,
            InstanceId instance,
            Instant bucketStart,
            Map<Meter.Id, Previous> current) {
        current.put(id, new Previous(cumulative, 0, null));
        double delta = before == null ? cumulative : Math.max(0, cumulative - before.count());
        if (before != null && delta == 0) {
            return null;
        }
        return new BusinessSample(
                instance, id.getName(), BusinessMetricType.COUNTER, tags(id), bucketStart, delta, null);
    }

    private @Nullable BusinessSample gaugeSample(Meter.Id id, double value, InstanceId instance, Instant bucketStart) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return null;
        }
        return new BusinessSample(instance, id.getName(), BusinessMetricType.GAUGE, tags(id), bucketStart, value, null);
    }

    private @Nullable BusinessSample timerSample(
            Meter.Id id,
            long count,
            double totalMicros,
            double maxMicros,
            @Nullable Previous before,
            InstanceId instance,
            Instant bucketStart,
            Map<Meter.Id, Previous> current) {
        LatencyHistogram exact = timings.snapshot(id);
        current.put(id, new Previous(count, totalMicros, exact));
        long countDelta = before == null ? count : Math.max(0, count - (long) before.count());
        if (before != null && countDelta == 0) {
            return null;
        }
        LatencyHistogram timing;
        if (exact != null) {
            timing = before == null || before.histogram() == null ? exact : exact.minus(before.histogram());
        } else {
            double totalDelta = before == null ? totalMicros : Math.max(0, totalMicros - before.totalMicros());
            long mean = countDelta == 0 ? 0 : Math.round(totalDelta / countDelta);
            timing = LatencyHistogram.singleBucket(countDelta, mean, (long) maxMicros);
        }
        return new BusinessSample(
                instance, id.getName(), BusinessMetricType.TIMER, tags(id), bucketStart, countDelta, timing);
    }

    private static Map<String, String> tags(Meter.Id id) {
        Map<String, String> tags = new HashMap<>();
        for (Tag tag : id.getTagsAsIterable()) {
            if (!tag.getKey().equals(OpticMetrics.BUSINESS_TAG)) {
                tags.put(tag.getKey(), tag.getValue());
            }
        }
        return tags;
    }

    private record Previous(
            double count, double totalMicros, @Nullable LatencyHistogram histogram) {}
}
