package in.codefarm.optic.query;

import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;

/** Time ranges offered by the UI and the chart step used for each (LLD §9). */
public enum RangePreset {
    M5("5m", Duration.ofMinutes(5), Duration.ofSeconds(10)),
    M15("15m", Duration.ofMinutes(15), Duration.ofSeconds(30)),
    H1("1h", Duration.ofHours(1), Duration.ofMinutes(1)),
    H24("24h", Duration.ofHours(24), Duration.ofMinutes(10));

    public static final RangePreset DEFAULT = M15;

    private final String label;
    private final Duration length;
    private final Duration step;

    RangePreset(String label, Duration length, Duration step) {
        this.label = label;
        this.length = length;
        this.step = step;
    }

    /** Parses a label such as {@code 15m}; unknown or missing values fall back to {@link #DEFAULT}. */
    public static RangePreset parse(String label) {
        String normalized = label.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(preset -> preset.label.equals(normalized))
                .findFirst()
                .orElse(DEFAULT);
    }

    public String label() {
        return label;
    }

    public Duration length() {
        return length;
    }

    public Duration step() {
        return step;
    }
}
