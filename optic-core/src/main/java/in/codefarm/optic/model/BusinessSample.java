package in.codefarm.optic.model;

import in.codefarm.optic.histogram.LatencyHistogram;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * One time bucket of a business metric.
 *
 * @param value counter: delta in the bucket; gauge: last value; timer: count
 * @param timing timer only
 */
public record BusinessSample(
        InstanceId instance,
        String name,
        BusinessMetricType type,
        Map<String, String> tags,
        Instant bucketStart,
        double value,
        @Nullable LatencyHistogram timing) {

    public BusinessSample {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(bucketStart, "bucketStart");
        tags = Map.copyOf(tags);
    }

    /** Stable textual form of the tags, sorted by key, e.g. {@code channel=web,region=eu}. */
    public String tagsKey() {
        StringBuilder key = new StringBuilder();
        new TreeMap<>(tags).forEach((k, v) -> {
            if (!key.isEmpty()) {
                key.append(',');
            }
            key.append(k).append('=').append(v);
        });
        return key.toString();
    }

    /** Merges another sample of the same series and start: counters and timers add up, gauges keep the latest. */
    public BusinessSample merge(BusinessSample later) {
        double mergedValue = type == BusinessMetricType.GAUGE ? later.value : value + later.value;
        LatencyHistogram mergedTiming =
                timing == null ? later.timing : later.timing == null ? timing : timing.merge(later.timing);
        return new BusinessSample(
                instance.latest(later.instance), name, type, tags, bucketStart, mergedValue, mergedTiming);
    }
}
