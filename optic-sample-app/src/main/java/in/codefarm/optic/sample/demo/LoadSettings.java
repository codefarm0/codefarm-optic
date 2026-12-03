package in.codefarm.optic.sample.demo;

import java.time.Duration;

/**
 * Load generator settings.
 *
 * @param requestsPerSecond target rate, 1 to {@value #MAX_RPS}
 * @param errorRate share of requests that hit the failing demo endpoint, 0 to 1
 * @param duration how long to run before stopping by itself
 */
public record LoadSettings(int requestsPerSecond, double errorRate, Duration duration) {

    public static final int MAX_RPS = 500;
    public static final Duration MAX_DURATION = Duration.ofHours(1);

    public LoadSettings {
        if (requestsPerSecond < 1 || requestsPerSecond > MAX_RPS) {
            throw new IllegalArgumentException("rps must be between 1 and " + MAX_RPS);
        }
        if (errorRate < 0 || errorRate > 1) {
            throw new IllegalArgumentException("errorRate must be between 0 and 1");
        }
        if (duration.isNegative() || duration.isZero() || duration.compareTo(MAX_DURATION) > 0) {
            throw new IllegalArgumentException("seconds must be between 1 and " + MAX_DURATION.toSeconds());
        }
    }
}
