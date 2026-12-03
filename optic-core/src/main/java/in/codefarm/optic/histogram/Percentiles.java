package in.codefarm.optic.histogram;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Percentiles computed from a {@link LatencyHistogram} by linear interpolation inside the target bucket. */
public final class Percentiles {

    private Percentiles() {}

    public static List<Duration> of(LatencyHistogram histogram, double... quantiles) {
        List<Duration> values = new ArrayList<>(quantiles.length);
        for (double quantile : quantiles) {
            values.add(value(histogram, quantile));
        }
        return List.copyOf(values);
    }

    public static Duration value(LatencyHistogram histogram, double quantile) {
        if (quantile < 0 || quantile > 1) {
            throw new IllegalArgumentException("Quantile must be within [0, 1] but was " + quantile);
        }
        long total = histogram.totalCount();
        if (total == 0) {
            return Duration.ZERO;
        }
        double rank = quantile * total;
        long cumulative = 0;
        for (int i = 0; i < HistogramBuckets.COUNT; i++) {
            long count = histogram.countAt(i);
            if (count == 0) {
                continue;
            }
            if (cumulative + count >= rank) {
                return microsToDuration(interpolate(histogram, i, (rank - cumulative) / count));
            }
            cumulative += count;
        }
        return histogram.max();
    }

    private static long interpolate(LatencyHistogram histogram, int bucket, double fraction) {
        if (HistogramBuckets.isInfinite(bucket)) {
            return histogram.maxMicros();
        }
        long lower = HistogramBuckets.lowerBoundMicros(bucket);
        long upper = HistogramBuckets.upperBoundMicros(bucket);
        long interpolated = lower + Math.round(fraction * (upper - lower));
        // Never report a percentile above the largest value actually observed.
        return Math.min(interpolated, histogram.maxMicros());
    }

    private static Duration microsToDuration(long micros) {
        return Duration.ofNanos(micros * 1000);
    }
}
