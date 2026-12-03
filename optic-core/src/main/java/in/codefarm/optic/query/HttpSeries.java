package in.codefarm.optic.query;

import in.codefarm.optic.model.HttpBucket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Re-buckets raw HTTP buckets into the steps of a {@link TimeRange} and derives chart series. */
final class HttpSeries {

    static final String THROUGHPUT = "throughput";
    static final String P50 = "p50";
    static final String P95 = "p95";
    static final String P99 = "p99";
    static final String ERROR_RATE = "errorRate";

    private HttpSeries() {}

    static SeriesSet of(TimeRange range, List<HttpBucket> buckets) {
        List<List<HttpBucket>> steps = new ArrayList<>(range.stepCount());
        for (int i = 0; i < range.stepCount(); i++) {
            steps.add(new ArrayList<>());
        }
        for (HttpBucket bucket : buckets) {
            int index = range.stepIndexOf(bucket.bucketStart());
            if (index >= 0) {
                steps.get(index).add(bucket);
            }
        }
        List<@Nullable Double> throughput = new ArrayList<>();
        List<@Nullable Double> p50 = new ArrayList<>();
        List<@Nullable Double> p95 = new ArrayList<>();
        List<@Nullable Double> p99 = new ArrayList<>();
        List<@Nullable Double> errorRate = new ArrayList<>();
        for (List<HttpBucket> step : steps) {
            HttpStats stats = HttpStats.of(step);
            throughput.add(stats.perSecond(range.stepSeconds()));
            boolean hasData = stats.requests() > 0;
            p50.add(hasData ? millis(stats.p50()) : null);
            p95.add(hasData ? millis(stats.p95()) : null);
            p99.add(hasData ? millis(stats.p99()) : null);
            errorRate.add(hasData ? stats.errorRate() : null);
        }
        Map<String, List<@Nullable Double>> series = new LinkedHashMap<>();
        series.put(THROUGHPUT, throughput);
        series.put(P50, p50);
        series.put(P95, p95);
        series.put(P99, p99);
        series.put(ERROR_RATE, errorRate);
        return new SeriesSet(range.stepStartsEpochSeconds(), series);
    }

    private static double millis(Duration duration) {
        return duration.toNanos() / 1_000_000.0;
    }
}
