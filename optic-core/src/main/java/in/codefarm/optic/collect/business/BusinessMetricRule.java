package in.codefarm.optic.collect.business;

import in.codefarm.optic.model.BusinessMetricType;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A config-driven business metric (LLD §8.5a).
 *
 * @param name metric name
 * @param type counter or timer
 * @param pointcut AspectJ pointcut expression
 * @param when SpEL condition evaluated after the method returns, or {@code null}
 * @param tags tag name to SpEL expression
 * @param recordFailures whether thrown exceptions are recorded too, tagged {@code outcome=error}
 */
public record BusinessMetricRule(
        String name,
        BusinessMetricType type,
        String pointcut,
        @Nullable String when,
        Map<String, String> tags,
        boolean recordFailures) {

    public BusinessMetricRule {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(pointcut, "pointcut");
        if (type == BusinessMetricType.GAUGE) {
            throw new IllegalArgumentException("Config-driven business metric '" + name + "' cannot be a gauge");
        }
        tags = Map.copyOf(tags);
    }
}
