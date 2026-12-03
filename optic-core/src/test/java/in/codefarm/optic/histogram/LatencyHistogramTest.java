package in.codefarm.optic.histogram;

import static in.codefarm.optic.testing.Fixtures.latencies;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class LatencyHistogramTest {

    @Test
    void recordsIntoUpperInclusiveBuckets() {
        LatencyHistogram histogram = latencies(1, 2, 3, 10_001);

        assertThat(histogram.countAt(0)).isEqualTo(1); // <= 1ms
        assertThat(histogram.countAt(1)).isEqualTo(1); // <= 2ms
        assertThat(histogram.countAt(2)).isEqualTo(1); // <= 5ms
        assertThat(histogram.countAt(HistogramBuckets.COUNT - 1)).isEqualTo(1); // +Inf
        assertThat(histogram.totalCount()).isEqualTo(4);
        assertThat(histogram.max()).isEqualTo(Duration.ofMillis(10_001));
    }

    @Test
    void percentilesOfUniformDistributionAreWithinBucketResolution() {
        LatencyHistogram histogram = latencies(LongStream.rangeClosed(1, 1000).toArray());

        assertThat(Percentiles.value(histogram, 0.5).toMillis()).isBetween(450L, 550L);
        assertThat(Percentiles.value(histogram, 0.95).toMillis()).isBetween(900L, 1000L);
        assertThat(Percentiles.value(histogram, 0.99).toMillis()).isBetween(950L, 1000L);
    }

    @Test
    void percentileOfConstantLatencyNeverExceedsObservedMax() {
        LatencyHistogram histogram = latencies(120, 120, 120, 120);

        assertThat(Percentiles.value(histogram, 0.99)).isEqualTo(Duration.ofMillis(120));
    }

    @Test
    void infiniteBucketReportsMax() {
        LatencyHistogram histogram = latencies(5, 42_000);

        assertThat(Percentiles.value(histogram, 0.99)).isEqualTo(Duration.ofMillis(42_000));
    }

    @Test
    void emptyHistogramHasZeroPercentiles() {
        assertThat(Percentiles.of(LatencyHistogram.empty(), 0.5, 0.99)).containsExactly(Duration.ZERO, Duration.ZERO);
    }

    @Test
    void mergeIsAssociativeAndCommutative() {
        LatencyHistogram a = latencies(1, 50, 900);
        LatencyHistogram b = latencies(3, 3, 12_000);
        LatencyHistogram c = latencies(700);

        assertThat(a.merge(b).merge(c)).isEqualTo(a.merge(b.merge(c)));
        assertThat(a.merge(b)).isEqualTo(b.merge(a));
        assertThat(a.merge(b).merge(c).totalCount()).isEqualTo(7);
        assertThat(a.merge(LatencyHistogram.empty())).isEqualTo(a);
    }

    @Test
    void mergedPercentilesMatchRecordingEverythingInOneHistogram() {
        LatencyHistogram merged = latencies(10, 20, 30).merge(latencies(400, 500));

        assertThat(Percentiles.of(merged, 0.5, 0.95))
                .isEqualTo(Percentiles.of(latencies(10, 20, 30, 400, 500), 0.5, 0.95));
    }

    @Test
    void rejectsWrongNumberOfBuckets() {
        assertThatIllegalArgumentException().isThrownBy(() -> LatencyHistogram.of(new long[3], 0, 0));
    }

    @Test
    void rejectsQuantileOutsideUnitInterval() {
        assertThatIllegalArgumentException().isThrownBy(() -> Percentiles.value(latencies(1), 1.5));
    }

    @Test
    void singleBucketHistogramKeepsCountAndMean() {
        LatencyHistogram histogram = LatencyHistogram.singleBucket(4, 80_000, 95_000);

        assertThat(histogram.totalCount()).isEqualTo(4);
        assertThat(histogram.mean()).isEqualTo(Duration.ofMillis(80));
    }
}
