package in.codefarm.optic.query;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Query window {@code [from, to)} split into equal steps.
 *
 * @param from inclusive start, aligned to the step
 * @param to exclusive end, aligned to the step
 * @param step chart resolution
 */
public record TimeRange(Instant from, Instant to, Duration step) {

    public TimeRange {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (step.isZero() || step.isNegative() || !to.isAfter(from)) {
            throw new IllegalArgumentException("Require from < to and a positive step");
        }
    }

    /** The preset's window ending at the step boundary at or after {@code now}. */
    public static TimeRange ending(Instant now, RangePreset preset) {
        long stepMillis = preset.step().toMillis();
        long alignedEnd = Math.ceilDiv(now.toEpochMilli() + 1, stepMillis) * stepMillis;
        Instant to = Instant.ofEpochMilli(alignedEnd);
        return new TimeRange(to.minus(preset.length()), to, preset.step());
    }

    public int stepCount() {
        return Math.toIntExact(Math.ceilDiv(Duration.between(from, to).toMillis(), step.toMillis()));
    }

    /** Index of the step containing {@code instant}, or {@code -1} if outside the range. */
    public int stepIndexOf(Instant instant) {
        if (instant.isBefore(from) || !instant.isBefore(to)) {
            return -1;
        }
        return (int) (Duration.between(from, instant).toMillis() / step.toMillis());
    }

    public List<Long> stepStartsEpochSeconds() {
        List<Long> starts = new ArrayList<>(stepCount());
        for (int i = 0; i < stepCount(); i++) {
            starts.add(from.plus(step.multipliedBy(i)).getEpochSecond());
        }
        return starts;
    }

    public double stepSeconds() {
        return step.toMillis() / 1000.0;
    }

    public double lengthSeconds() {
        return Duration.between(from, to).toMillis() / 1000.0;
    }
}
