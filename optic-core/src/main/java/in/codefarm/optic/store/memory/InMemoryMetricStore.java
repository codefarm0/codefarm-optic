package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.store.spi.BusinessQuery;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.MetricStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded in-memory {@link MetricStore}: one {@link BucketRing} per series, capped number of series. */
public final class InMemoryMetricStore implements MetricStore {

    private static final Logger log = LoggerFactory.getLogger(InMemoryMetricStore.class);
    private static final long WARN_INTERVAL_MILLIS = 60_000;

    private final Clock clock;
    private final Duration resolution;
    private final Duration retention;
    private final int maxSeries;
    private final int slotsPerSeries;
    private final Map<HttpSeriesKey, BucketRing<HttpBucket>> httpSeries = new ConcurrentHashMap<>();
    private final Map<BusinessSeriesKey, BucketRing<BusinessSample>> businessSeries = new ConcurrentHashMap<>();
    private final AtomicInteger seriesCount = new AtomicInteger();
    private final LongAdder droppedSeries = new LongAdder();
    private final AtomicLong lastDropWarning = new AtomicLong(Long.MIN_VALUE);

    public InMemoryMetricStore(Clock clock, Duration resolution, Duration retention, int maxSeries) {
        if (resolution.toSeconds() < 1 || retention.compareTo(resolution) < 0 || maxSeries < 1) {
            throw new IllegalArgumentException("Require resolution >= 1s, retention >= resolution, maxSeries >= 1");
        }
        this.clock = clock;
        this.resolution = resolution;
        this.retention = retention;
        this.maxSeries = maxSeries;
        this.slotsPerSeries = Math.toIntExact(retention.toSeconds() / resolution.toSeconds());
    }

    @Override
    public void writeHttp(List<HttpBucket> buckets) {
        Instant oldest = oldestRetained();
        for (HttpBucket bucket : buckets) {
            if (bucket.bucketStart().isBefore(oldest)) {
                continue;
            }
            var key = new HttpSeriesKey(
                    bucket.instance().application(), bucket.instance().key(), bucket.endpoint());
            BucketRing<HttpBucket> ring = ringFor(httpSeries, key, HttpBucket::bucketStart, HttpBucket::merge);
            if (ring != null) {
                ring.write(bucket);
            }
        }
    }

    @Override
    public void writeBusiness(List<BusinessSample> samples) {
        Instant oldest = oldestRetained();
        for (BusinessSample sample : samples) {
            if (sample.bucketStart().isBefore(oldest)) {
                continue;
            }
            var key = new BusinessSeriesKey(
                    sample.instance().application(), sample.instance().key(), sample.name(), sample.tagsKey());
            BucketRing<BusinessSample> ring =
                    ringFor(businessSeries, key, BusinessSample::bucketStart, BusinessSample::merge);
            if (ring != null) {
                ring.write(sample);
            }
        }
    }

    @Override
    public List<HttpBucket> queryHttp(HttpQuery query) {
        Instant from = latest(query.from(), oldestRetained());
        List<HttpBucket> result = new ArrayList<>();
        httpSeries.forEach((key, ring) -> {
            if (query.instances().matches(key.application(), key.instanceKey())
                    && (query.endpoint() == null || query.endpoint().equals(key.endpoint()))) {
                result.addAll(ring.read(from, query.to()));
            }
        });
        return result;
    }

    @Override
    public List<BusinessSample> queryBusiness(BusinessQuery query) {
        Instant from = latest(query.from(), oldestRetained());
        List<BusinessSample> result = new ArrayList<>();
        businessSeries.forEach((key, ring) -> {
            if (query.instances().matches(key.application(), key.instanceKey())
                    && (query.name() == null || query.name().equals(key.name()))) {
                result.addAll(ring.read(from, query.to()));
            }
        });
        return result;
    }

    /** Number of series rejected because {@code optic.metrics.max-series} was reached. */
    public long droppedSeries() {
        return droppedSeries.sum();
    }

    public int seriesCount() {
        return seriesCount.get();
    }

    private <K, T> @Nullable BucketRing<T> ringFor(
            Map<K, BucketRing<T>> series, K key, Function<T, Instant> startOf, BinaryOperator<T> merge) {
        BucketRing<T> existing = series.get(key);
        if (existing != null) {
            return existing;
        }
        if (seriesCount.get() >= maxSeries) {
            droppedSeries.increment();
            warnSeriesDropped();
            return null;
        }
        seriesCount.incrementAndGet();
        var ring = new BucketRing<>(slotsPerSeries, resolution, startOf, merge);
        series.put(key, ring);
        return ring;
    }

    private void warnSeriesDropped() {
        long now = clock.millis();
        long last = lastDropWarning.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastDropWarning.compareAndSet(last, now)) {
            log.warn(
                    "Optic metric series limit ({}) reached; new series are dropped. Raise optic.metrics.max-series"
                            + " or reduce endpoint/tag cardinality.",
                    maxSeries);
        }
    }

    private Instant oldestRetained() {
        return clock.instant().minus(retention);
    }

    private static Instant latest(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private record HttpSeriesKey(String application, String instanceKey, EndpointKey endpoint) {}

    private record BusinessSeriesKey(String application, String instanceKey, String name, String tagsKey) {}
}
