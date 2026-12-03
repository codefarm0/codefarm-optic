package in.codefarm.optic.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TimeRangeTest {

    @Test
    void endsOnNextStepBoundaryAndCoversPresetLength() {
        Instant now = Instant.parse("2026-01-01T10:00:07Z");

        TimeRange range = TimeRange.ending(now, RangePreset.M5);

        assertThat(range.to()).isEqualTo(Instant.parse("2026-01-01T10:00:10Z"));
        assertThat(range.from()).isEqualTo(Instant.parse("2026-01-01T09:55:10Z"));
        assertThat(range.stepCount()).isEqualTo(30);
    }

    @Test
    void stepsMatchPresetResolution() {
        Instant now = Instant.parse("2026-01-01T10:00:00Z");

        assertThat(TimeRange.ending(now, RangePreset.M15).stepCount()).isEqualTo(30);
        assertThat(TimeRange.ending(now, RangePreset.H1).stepCount()).isEqualTo(60);
        assertThat(TimeRange.ending(now, RangePreset.H24).stepCount()).isEqualTo(144);
    }

    @Test
    void mapsInstantsToStepIndexes() {
        var range = new TimeRange(Instant.EPOCH, Instant.EPOCH.plusSeconds(60), Duration.ofSeconds(30));

        assertThat(range.stepIndexOf(Instant.EPOCH)).isZero();
        assertThat(range.stepIndexOf(Instant.EPOCH.plusSeconds(45))).isEqualTo(1);
        assertThat(range.stepIndexOf(Instant.EPOCH.plusSeconds(60))).isEqualTo(-1);
        assertThat(range.stepIndexOf(Instant.EPOCH.minusSeconds(1))).isEqualTo(-1);
    }

    @Test
    void parsesPresetLabelsWithFallback() {
        assertThat(RangePreset.parse("1h")).isEqualTo(RangePreset.H1);
        assertThat(RangePreset.parse("bogus")).isEqualTo(RangePreset.DEFAULT);
    }
}
