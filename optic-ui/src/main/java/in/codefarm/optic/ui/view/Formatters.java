package in.codefarm.optic.ui.view;

import in.codefarm.optic.query.PathStep;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Number, duration and time formatting for templates (exposed as {@code fmt}). */
public final class Formatters {

    private static final Locale LOCALE = Locale.US;
    private static final int SPARK_WIDTH = 120;
    private static final int SPARK_TOP = 4;
    private static final int SPARK_BOTTOM = 28;

    private final DateTimeFormatter time;
    private final DateTimeFormatter timeMillis;
    private final DateTimeFormatter dateTime;

    public Formatters(ZoneId zone) {
        this.time = DateTimeFormatter.ofPattern("HH:mm:ss", LOCALE).withZone(zone);
        this.timeMillis = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", LOCALE).withZone(zone);
        this.dateTime =
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", LOCALE).withZone(zone);
    }

    /** Human duration with unit, e.g. {@code 850 µs}, {@code 4.2 ms}, {@code 182 ms}, {@code 1.42 s}. */
    public String duration(Duration duration) {
        return durationNumber(duration) + " " + durationUnit(duration);
    }

    public String durationNumber(Duration duration) {
        long nanos = duration.toNanos();
        if (nanos < 1_000_000) {
            return String.format(LOCALE, "%d", nanos / 1_000);
        }
        if (nanos < 10_000_000) {
            return String.format(LOCALE, "%.1f", nanos / 1_000_000.0);
        }
        if (nanos < 1_000_000_000) {
            return String.format(LOCALE, "%d", Math.round(nanos / 1_000_000.0));
        }
        if (nanos < 60_000_000_000L) {
            return String.format(LOCALE, "%.2f", nanos / 1_000_000_000.0);
        }
        return String.format(LOCALE, "%.1f", nanos / 60_000_000_000.0);
    }

    public String durationUnit(Duration duration) {
        long nanos = duration.toNanos();
        if (nanos < 1_000_000) {
            return "µs";
        }
        if (nanos < 1_000_000_000) {
            return "ms";
        }
        return nanos < 60_000_000_000L ? "s" : "min";
    }

    /** Requests per minute from a per-second rate, e.g. {@code 1,248} or {@code 3.5}. */
    public String perMinute(double perSecond) {
        return rate(perSecond * 60);
    }

    public String rate(double value) {
        if (value == 0) {
            return "0";
        }
        return value < 10 ? String.format(LOCALE, "%.1f", value) : String.format(LOCALE, "%,d", Math.round(value));
    }

    public String count(long value) {
        return String.format(LOCALE, "%,d", value);
    }

    public String number(double value) {
        if (Math.abs(value) >= 100 || value == Math.rint(value)) {
            return String.format(LOCALE, "%,d", Math.round(value));
        }
        return String.format(LOCALE, "%,.2f", value);
    }

    /** A ratio in {@code [0, 1]} as a percentage number without sign, e.g. {@code 0.84}. */
    public String percent(double ratio) {
        double percent = ratio * 100;
        return percent >= 10 ? String.format(LOCALE, "%.1f", percent) : String.format(LOCALE, "%.2f", percent);
    }

    public String time(Instant instant) {
        return time.format(instant);
    }

    public String timeMillis(Instant instant) {
        return timeMillis.format(instant);
    }

    public String dateTime(Instant instant) {
        return dateTime.format(instant);
    }

    /** Coarse elapsed time, e.g. {@code 4s}, {@code 12 min}, {@code 3 h}. */
    public String elapsed(Duration duration) {
        long seconds = Math.max(0, duration.toSeconds());
        if (seconds < 60) {
            return seconds + "s";
        }
        if (seconds < 3600) {
            return seconds / 60 + " min";
        }
        if (seconds < 86_400) {
            return seconds / 3600 + " h";
        }
        return seconds / 86_400 + " d";
    }

    /** SVG path for a 120×32 sparkline; missing points count as zero. */
    public String sparkline(List<@Nullable Double> values) {
        if (values.isEmpty()) {
            return "M0 " + SPARK_BOTTOM + " L" + SPARK_WIDTH + " " + SPARK_BOTTOM;
        }
        double max = values.stream().mapToDouble(v -> v == null ? 0 : v).max().orElse(0);
        StringBuilder path = new StringBuilder();
        double step = values.size() == 1 ? SPARK_WIDTH : (double) SPARK_WIDTH / (values.size() - 1);
        for (int i = 0; i < values.size(); i++) {
            Double value = values.get(i);
            double ratio = max <= 0 || value == null ? 0 : value / max;
            double y = SPARK_BOTTOM - ratio * (SPARK_BOTTOM - SPARK_TOP);
            path.append(i == 0 ? "M" : " L").append(String.format(LOCALE, "%.1f %.1f", i * step, y));
        }
        if (values.size() == 1) {
            path.append(String.format(LOCALE, " L%d %.1f", SPARK_WIDTH, SPARK_BOTTOM - (max > 0 ? 24.0 : 0.0)));
        }
        return path.toString();
    }

    /**
     * Tags that follow a step in the nested list of steps. Steps come as a flat list in call order, because Thymeleaf
     * allows only 100 nested fragments and a request path can be deeper.
     */
    public String afterStep(List<PathStep> steps, PathStep step) {
        if (!step.children().isEmpty()) {
            return "<ol>";
        }
        int next = step.index() + 1;
        int nextDepth = next < steps.size() ? steps.get(next).depth() : 0;
        return "</li>" + "</ol></li>".repeat(step.depth() - nextDepth);
    }

    /** CSS width for a bar, e.g. {@code width:52.0%}; never less than 1% for non-zero values. */
    public String width(double value, double max) {
        if (max <= 0 || value <= 0) {
            return "width:0%";
        }
        return String.format(LOCALE, "width:%.1f%%", Math.max(1, Math.min(100, value / max * 100)));
    }

    /** Short form of a trace or span id, e.g. the first 8 hex characters. */
    public String shortId(String id) {
        return id.length() <= 8 ? id : id.substring(0, 8);
    }
}
