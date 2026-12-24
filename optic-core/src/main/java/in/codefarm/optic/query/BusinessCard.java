package in.codefarm.optic.query;

import in.codefarm.optic.model.BusinessMetricType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One business metric summarised over a time range.
 *
 * @param service application that reports the metric
 * @param name metric name
 * @param type counter, gauge or timer
 * @param value counter: total in range; gauge: latest value; timer: number of calls
 * @param perMinute counter and timer: average per minute
 * @param p95 timer only: 95th percentile
 * @param mean timer only: mean duration
 * @param series per-step values for the sparkline
 * @param breakdown top values of the first tag, if any
 */
public record BusinessCard(
        String service,
        String name,
        BusinessMetricType type,
        double value,
        double perMinute,
        @Nullable Duration p95,
        @Nullable Duration mean,
        List<@Nullable Double> series,
        List<TagShare> breakdown) {

    public BusinessCard {
        series = Collections.unmodifiableList(new ArrayList<>(series));
        breakdown = List.copyOf(breakdown);
    }
}
