package in.codefarm.optic.histogram;

import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;
import org.jspecify.annotations.Nullable;

/**
 * Immutable snapshot of a fixed-boundary latency histogram. Percentiles are never stored; they are computed from
 * merged histograms at query time so that merging across buckets and instances stays exact (LLD §5.1).
 */
public final class LatencyHistogram {

    private static final LatencyHistogram EMPTY = new LatencyHistogram(new long[HistogramBuckets.COUNT], 0, 0);

    private final long[] counts;
    private final long totalCount;
    private final long sumMicros;
    private final long maxMicros;

    private LatencyHistogram(long[] counts, long sumMicros, long maxMicros) {
        this.counts = counts;
        this.totalCount = Arrays.stream(counts).sum();
        this.sumMicros = sumMicros;
        this.maxMicros = maxMicros;
    }

    public static LatencyHistogram empty() {
        return EMPTY;
    }

    public static LatencyHistogram of(long[] counts, long sumMicros, long maxMicros) {
        if (counts.length != HistogramBuckets.COUNT) {
            throw new IllegalArgumentException(
                    "Expected " + HistogramBuckets.COUNT + " bucket counts but got " + counts.length);
        }
        if (Arrays.stream(counts).anyMatch(count -> count < 0) || sumMicros < 0 || maxMicros < 0) {
            throw new IllegalArgumentException("Histogram values must not be negative");
        }
        return new LatencyHistogram(counts.clone(), sumMicros, maxMicros);
    }

    /** Histogram holding {@code count} observations that all fall into the bucket of {@code meanMicros}. */
    public static LatencyHistogram singleBucket(long count, long meanMicros, long maxMicros) {
        long[] counts = new long[HistogramBuckets.COUNT];
        counts[HistogramBuckets.indexOfMicros(meanMicros)] = count;
        return new LatencyHistogram(counts, meanMicros * count, Math.max(maxMicros, meanMicros));
    }

    public LatencyHistogram merge(LatencyHistogram other) {
        if (other.totalCount == 0) {
            return this;
        }
        if (totalCount == 0) {
            return other;
        }
        long[] merged = new long[HistogramBuckets.COUNT];
        for (int i = 0; i < merged.length; i++) {
            merged[i] = counts[i] + other.counts[i];
        }
        return new LatencyHistogram(merged, sumMicros + other.sumMicros, Math.max(maxMicros, other.maxMicros));
    }

    /**
     * Difference to an earlier snapshot of the same cumulative recorder, e.g. the observations of one flush interval.
     * The max cannot be derived for an interval, so the cumulative max is kept (it only bounds percentiles).
     */
    public LatencyHistogram minus(LatencyHistogram earlier) {
        long[] delta = new long[HistogramBuckets.COUNT];
        for (int i = 0; i < delta.length; i++) {
            delta[i] = Math.max(0, counts[i] - earlier.counts[i]);
        }
        return new LatencyHistogram(delta, Math.max(0, sumMicros - earlier.sumMicros), maxMicros);
    }

    public long countAt(int bucketIndex) {
        return counts[bucketIndex];
    }

    public long[] counts() {
        return counts.clone();
    }

    public long totalCount() {
        return totalCount;
    }

    public long sumMicros() {
        return sumMicros;
    }

    public long maxMicros() {
        return maxMicros;
    }

    public Duration max() {
        return Duration.ofNanos(maxMicros * 1000);
    }

    public Duration mean() {
        return totalCount == 0 ? Duration.ZERO : Duration.ofNanos(sumMicros * 1000 / totalCount);
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof LatencyHistogram that
                && sumMicros == that.sumMicros
                && maxMicros == that.maxMicros
                && Arrays.equals(counts, that.counts);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(counts) + Long.hashCode(sumMicros);
    }

    @Override
    public String toString() {
        return "LatencyHistogram[count=" + totalCount + ", sumMicros=" + sumMicros + ", maxMicros=" + maxMicros
                + ", counts=" + Arrays.toString(counts) + "]";
    }

    /** Lock-free writer used by collectors; take a {@link #snapshot()} to get an immutable histogram. */
    public static final class Recorder {

        private final LongAdder[] counts = new LongAdder[HistogramBuckets.COUNT];
        private final LongAdder sumMicros = new LongAdder();
        private final LongAccumulator maxMicros = new LongAccumulator(Math::max, 0);

        public Recorder() {
            for (int i = 0; i < counts.length; i++) {
                counts[i] = new LongAdder();
            }
        }

        public void recordNanos(long nanos) {
            recordMicros(Math.max(0, nanos) / 1000);
        }

        public void recordMicros(long micros) {
            long value = Math.max(0, micros);
            counts[HistogramBuckets.indexOfMicros(value)].increment();
            sumMicros.add(value);
            maxMicros.accumulate(value);
        }

        public LatencyHistogram snapshot() {
            long[] snapshot = new long[counts.length];
            for (int i = 0; i < counts.length; i++) {
                snapshot[i] = counts[i].sum();
            }
            return new LatencyHistogram(snapshot, sumMicros.sum(), maxMicros.get());
        }
    }
}
