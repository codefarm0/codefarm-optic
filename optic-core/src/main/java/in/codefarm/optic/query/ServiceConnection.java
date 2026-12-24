package in.codefarm.optic.query;

import java.time.Duration;

/**
 * Calls from one service to another in a time range.
 *
 * @param caller service that made the calls
 * @param called service or host that was called
 * @param calls number of calls
 * @param errors number of failed calls
 * @param perMinute average calls per minute
 * @param p50 median duration, measured by the caller
 * @param p95 95th percentile duration
 * @param silence time since the latest call
 */
public record ServiceConnection(
        String caller,
        String called,
        long calls,
        long errors,
        double perMinute,
        Duration p50,
        Duration p95,
        Duration silence) {

    private static final double FAILING = 0.05;

    /** Failed calls in {@code [0, 1]}. */
    public double errorRate() {
        return calls == 0 ? 0 : (double) errors / calls;
    }

    /** Whether the map draws attention to it. */
    public boolean isFailing() {
        return errorRate() >= FAILING;
    }

    public boolean touches(String service) {
        return caller.equals(service) || called.equals(service);
    }

    public boolean isBetween(String from, String to) {
        return caller.equals(from) && called.equals(to);
    }
}
