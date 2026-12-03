package in.codefarm.optic.autoconfigure;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Adds Optic's defaults as the lowest-precedence property source, so any user setting wins (LLD §12.3).
 *
 * <p>{@code management.tracing.sampling.probability=1.0} makes every request produce a trace, which is what you
 * want in development. Lower it in production.
 *
 * <p>When no OTLP endpoint is configured at all, OTLP export of metrics, traces and logs is switched off: Optic
 * captures everything in-process, and {@code spring-boot-starter-opentelemetry} would otherwise try to reach
 * {@code localhost:4318} and log a warning every minute. Any OTLP endpoint or explicit setting keeps Boot's behaviour.
 */
public final class OpticEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "opticDefaults";

    static final List<String> OTLP_EXPORT_SWITCHES = List.of(
            "management.otlp.metrics.export.enabled",
            "management.otlp.tracing.export.enabled",
            "management.otlp.logging.export.enabled");

    static final List<String> OTLP_ENDPOINTS = List.of(
            "management.otlp.metrics.export.url",
            "management.otlp.tracing.endpoint",
            "management.otlp.logging.endpoint",
            "management.opentelemetry.otlp.endpoint",
            "management.opentelemetry.tracing.export.otlp.endpoint",
            "management.opentelemetry.logging.export.otlp.endpoint",
            "OTEL_EXPORTER_OTLP_ENDPOINT",
            "OTEL_EXPORTER_OTLP_METRICS_ENDPOINT",
            "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT",
            "OTEL_EXPORTER_OTLP_LOGS_ENDPOINT");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!environment.getProperty("optic.enabled", Boolean.class, true)
                || environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            return;
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("management.tracing.sampling.probability", "1.0");
        defaults.put("management.observations.annotations.enabled", "true");
        if (!hasOtlpEndpoint(environment)) {
            OTLP_EXPORT_SWITCHES.forEach(property -> defaults.put(property, "false"));
        }
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }

    static boolean hasOtlpEndpoint(ConfigurableEnvironment environment) {
        return OTLP_ENDPOINTS.stream().anyMatch(environment::containsProperty);
    }
}
