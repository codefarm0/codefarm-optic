package in.codefarm.optic.query;

import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.histogram.Percentiles;
import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.store.spi.BusinessQuery;
import in.codefarm.optic.store.spi.MetricStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Business metric cards and series (LLD §9). Named {@code BusinessMetricQuery} so it does not clash with the store
 * SPI's {@code BusinessQuery} record.
 */
public final class BusinessMetricQuery {

    static final String VALUE = "value";
    static final int TOP_TAG_VALUES = 3;

    /** Tags added automatically by Micrometer annotations and Optic rules; never interesting as a breakdown. */
    private static final Set<String> TECHNICAL_TAGS =
            Set.of("class", "method", "result", "exception", "outcome", "error");

    private final MetricStore metrics;

    public BusinessMetricQuery(MetricStore metrics) {
        this.metrics = metrics;
    }

    public List<BusinessCard> list(TimeRange range, InstanceScope scope) {
        // By name, then service: two services may use the same metric name for different things.
        Map<String, Map<String, List<BusinessSample>>> byName =
                metrics.queryBusiness(new BusinessQuery(scope.toFilter(), range.from(), range.to(), null)).stream()
                        .collect(Collectors.groupingBy(
                                BusinessSample::name,
                                TreeMap::new,
                                Collectors.groupingBy(
                                        sample -> sample.instance().application(), TreeMap::new, Collectors.toList())));
        List<BusinessCard> cards = new ArrayList<>(byName.size());
        byName.forEach((name, byService) ->
                byService.forEach((service, samples) -> cards.add(card(service, name, samples, range))));
        return cards;
    }

    public SeriesSet series(String name, TimeRange range, InstanceScope scope) {
        List<BusinessSample> samples =
                metrics.queryBusiness(new BusinessQuery(scope.toFilter(), range.from(), range.to(), name));
        Map<String, List<@Nullable Double>> series = new LinkedHashMap<>();
        series.put(VALUE, steps(samples, range));
        return new SeriesSet(range.stepStartsEpochSeconds(), series);
    }

    private static BusinessCard card(String service, String name, List<BusinessSample> samples, TimeRange range) {
        BusinessMetricType type = samples.getFirst().type();
        List<@Nullable Double> series = steps(samples, range);
        return switch (type) {
            case GAUGE -> new BusinessCard(service, name, type, latestTotal(samples), 0, null, null, series, List.of());
            case COUNTER -> {
                double total =
                        samples.stream().mapToDouble(BusinessSample::value).sum();
                yield new BusinessCard(
                        service,
                        name,
                        type,
                        total,
                        perMinute(total, range),
                        null,
                        null,
                        series,
                        breakdown(samples, total));
            }
            case TIMER -> {
                double calls =
                        samples.stream().mapToDouble(BusinessSample::value).sum();
                LatencyHistogram timing = merged(samples);
                yield new BusinessCard(
                        service,
                        name,
                        type,
                        calls,
                        perMinute(calls, range),
                        Percentiles.value(timing, 0.95),
                        timing.mean(),
                        series,
                        breakdown(samples, calls));
            }
        };
    }

    /** Counter: sum per step; gauge: latest total per step; timer: p95 in milliseconds per step. */
    private static List<@Nullable Double> steps(List<BusinessSample> samples, TimeRange range) {
        List<List<BusinessSample>> steps = new ArrayList<>(range.stepCount());
        for (int i = 0; i < range.stepCount(); i++) {
            steps.add(new ArrayList<>());
        }
        for (BusinessSample sample : samples) {
            int index = range.stepIndexOf(sample.bucketStart());
            if (index >= 0) {
                steps.get(index).add(sample);
            }
        }
        List<@Nullable Double> values = new ArrayList<>(steps.size());
        for (List<BusinessSample> step : steps) {
            if (step.isEmpty()) {
                values.add(null);
                continue;
            }
            values.add(
                    switch (step.getFirst().type()) {
                        case COUNTER ->
                            step.stream().mapToDouble(BusinessSample::value).sum();
                        case GAUGE -> latestTotal(step);
                        case TIMER -> Percentiles.value(merged(step), 0.95).toNanos() / 1_000_000.0;
                    });
        }
        return values;
    }

    /** Sum over series (instance + tags) of each series' most recent value. */
    private static double latestTotal(List<BusinessSample> samples) {
        Map<String, BusinessSample> latest = new HashMap<>();
        for (BusinessSample sample : samples) {
            String key = sample.instance().key() + '|' + sample.tagsKey();
            latest.merge(key, sample, (a, b) -> a.bucketStart().isAfter(b.bucketStart()) ? a : b);
        }
        return latest.values().stream().mapToDouble(BusinessSample::value).sum();
    }

    private static LatencyHistogram merged(List<BusinessSample> samples) {
        LatencyHistogram merged = LatencyHistogram.empty();
        for (BusinessSample sample : samples) {
            if (sample.timing() != null) {
                merged = merged.merge(sample.timing());
            }
        }
        return merged;
    }

    private static List<TagShare> breakdown(List<BusinessSample> samples, double total) {
        if (total <= 0) {
            return List.of();
        }
        String key = samples.stream()
                .flatMap(sample -> sample.tags().keySet().stream())
                .filter(tag -> !TECHNICAL_TAGS.contains(tag))
                .sorted()
                .findFirst()
                .orElse(null);
        if (key == null) {
            return List.of();
        }
        Map<String, Double> byValue = new HashMap<>();
        for (BusinessSample sample : samples) {
            byValue.merge(sample.tags().getOrDefault(key, "none"), sample.value(), Double::sum);
        }
        return byValue.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(TOP_TAG_VALUES)
                .map(entry -> new TagShare(key, entry.getKey(), entry.getValue() / total))
                .toList();
    }

    private static double perMinute(double total, TimeRange range) {
        return range.lengthSeconds() <= 0 ? 0 : total / range.lengthSeconds() * 60;
    }
}
