package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.LogLevel;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties for Codefarm Optic.
 *
 * @param enabled Whether Optic is enabled.
 * @param url Address of the Optic that receives this service's data, for example "http://localhost:8080/optic"; this
 * service then runs no dashboard of its own.
 * @param token Shared secret between services and the Optic they send to; use the same value on both sides.
 * @param flushInterval Time between two flushes of buffered signals to the stores.
 * @param metrics Metrics storage settings.
 * @param http HTTP request collection settings.
 * @param traces Trace collection settings.
 * @param logs Log capture settings.
 * @param business Business metric settings.
 * @param buffer Signal buffer settings.
 * @param store Store settings.
 * @param ui Built-in UI settings.
 * @param ingest Settings for receiving data from other services.
 * @param redact Redaction settings.
 */
@ConfigurationProperties("optic")
public record OpticProperties(
        @DefaultValue("true") boolean enabled,
        @Nullable URI url,
        @Nullable String token,
        @DefaultValue("2s") Duration flushInterval,
        @DefaultValue Metrics metrics,
        @DefaultValue Http http,
        @DefaultValue Traces traces,
        @DefaultValue Logs logs,
        @DefaultValue Business business,
        @DefaultValue Buffer buffer,
        @DefaultValue Store store,
        @DefaultValue Ui ui,
        @DefaultValue Ingest ingest,
        @DefaultValue Redact redact) {

    private static final Pattern HEADER_SAFE = Pattern.compile("[!-~]+");

    // DECISION: validated in compact constructors instead of @Validated so Optic does not force a Bean Validation
    // provider onto host applications. Invalid values fail startup with a binding error naming the property.
    public OpticProperties {
        requirePositive(flushInterval, "optic.flush-interval");
        url = url == null || url.toString().isBlank() ? null : url;
        if (url != null && !isHttpAddress(url)) {
            throw new IllegalArgumentException(
                    "optic.url must be an absolute http or https address such as http://localhost:8080/optic but was '"
                            + url + "'");
        }
        token = token == null || token.isBlank() ? null : token.strip();
        if (token != null && !HEADER_SAFE.matcher(token).matches()) {
            // Never repeat the value: it is a secret.
            throw new IllegalArgumentException("optic.token must contain only visible ASCII characters");
        }
    }

    /**
     * Metrics storage settings.
     *
     * @param enabled Whether metrics are collected.
     * @param resolution Size of one time bucket; at least 1s.
     * @param retention How long buckets are kept; at least the resolution.
     * @param maxSeries Maximum number of stored series (endpoint or business metric per instance).
     * @param maxConnections Maximum number of connections between services shown on the service map.
     */
    public record Metrics(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("10s") Duration resolution,
            @DefaultValue("1h") Duration retention,
            @DefaultValue("500") int maxSeries,
            @DefaultValue("500") int maxConnections) {

        public Metrics {
            if (resolution.toSeconds() < 1) {
                throw new IllegalArgumentException("optic.metrics.resolution must be at least 1s");
            }
            if (retention.compareTo(resolution) < 0) {
                throw new IllegalArgumentException("optic.metrics.retention must not be shorter than the resolution");
            }
            requirePositive(maxSeries, "optic.metrics.max-series");
            requirePositive(maxConnections, "optic.metrics.max-connections");
        }
    }

    /**
     * HTTP request collection settings.
     *
     * @param enabled Whether HTTP server requests are measured.
     * @param excludeActuator Whether requests to actuator endpoints are excluded.
     */
    public record Http(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("true") boolean excludeActuator) {}

    /**
     * Trace collection settings.
     *
     * @param enabled Whether finished spans are captured.
     * @param maxTraces Maximum number of recent traces kept.
     * @param maxSpansPerTrace Maximum number of spans kept per trace and service.
     * @param keepErrors Number of most recent error traces kept in addition to recent traces.
     * @param keepSlowest Number of slowest traces kept in addition to recent traces.
     * @param components Request path settings.
     * @param responseHeader Response header that carries the trace id, for example "X-Trace-Id"; no header when unset.
     */
    public record Traces(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("1000") int maxTraces,
            @DefaultValue("200") int maxSpansPerTrace,
            @DefaultValue("200") int keepErrors,
            @DefaultValue("50") int keepSlowest,
            @DefaultValue Components components,
            @Nullable String responseHeader) {

        private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9-]+");

        public Traces {
            requirePositive(maxTraces, "optic.traces.max-traces");
            requirePositive(maxSpansPerTrace, "optic.traces.max-spans-per-trace");
            requireNotNegative(keepErrors, "optic.traces.keep-errors");
            requireNotNegative(keepSlowest, "optic.traces.keep-slowest");
            components = components.cappedBelow(maxSpansPerTrace);
            responseHeader = responseHeader == null || responseHeader.isBlank() ? null : responseHeader.strip();
            if (responseHeader != null && !HEADER_NAME.matcher(responseHeader).matches()) {
                throw new IllegalArgumentException(
                        "optic.traces.response-header must contain only letters, digits and '-' but was '"
                                + responseHeader + "'");
            }
        }
    }

    /**
     * Request path settings.
     *
     * @param enabled Whether calls to application components are recorded as spans.
     * @param packages Comma-separated list of packages whose components are recorded; the application's own packages
     * when empty.
     * @param maxPerTrace Maximum number of component spans recorded per trace; kept below max-spans-per-trace.
     */
    public record Components(
            @DefaultValue("true") boolean enabled,
            @DefaultValue List<String> packages,
            @DefaultValue("100") int maxPerTrace) {

        public Components {
            requirePositive(maxPerTrace, "optic.traces.components.max-per-trace");
            packages = List.copyOf(packages);
        }

        // DECISION: capped instead of rejected, so an application that already uses a small max-spans-per-trace
        // still starts after upgrading (D-020).
        private Components cappedBelow(int maxSpansPerTrace) {
            int cap = Math.max(1, maxSpansPerTrace - 1);
            return maxPerTrace <= cap ? this : new Components(enabled, packages, cap);
        }
    }

    /**
     * Log capture settings.
     *
     * @param enabled Whether log events are captured.
     * @param minLevel Lowest level captured.
     * @param bufferSize Number of most recent log records kept.
     * @param mdcTraceIdKey MDC key holding the trace id.
     * @param mdcSpanIdKey MDC key holding the span id.
     */
    public record Logs(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("INFO") LogLevel minLevel,
            @DefaultValue("10000") int bufferSize,
            @DefaultValue("traceId") String mdcTraceIdKey,
            @DefaultValue("spanId") String mdcSpanIdKey) {

        public Logs {
            requirePositive(bufferSize, "optic.logs.buffer-size");
        }
    }

    /**
     * Business metric settings.
     *
     * @param enabled Whether business metrics are collected.
     * @param maxTagValues Maximum distinct values per tag per metric; further values become "other".
     * @param metrics Config-driven business metric rules.
     */
    public record Business(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("50") int maxTagValues,
            @DefaultValue List<BusinessRule> metrics) {

        public Business {
            requirePositive(maxTagValues, "optic.business.max-tag-values");
            metrics = List.copyOf(metrics);
        }
    }

    /**
     * A config-driven business metric.
     *
     * @param name Metric name, for example "orders.placed".
     * @param type Metric type: counter or timer.
     * @param pointcut AspectJ pointcut expression selecting the measured methods.
     * @param when SpEL condition evaluated after the method returns; the metric is recorded only when it is true.
     * @param tags Tag name to SpEL expression; expressions can use #args, #result and #method.
     * @param recordFailures Whether thrown exceptions are also recorded, with tag outcome=error.
     */
    public record BusinessRule(
            String name,
            @DefaultValue("COUNTER") BusinessMetricType type,
            String pointcut,
            @Nullable String when,
            @DefaultValue Map<String, String> tags,
            @DefaultValue("false") boolean recordFailures) {

        public BusinessRule {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("optic.business.metrics[].name must not be blank");
            }
            if (pointcut == null || pointcut.isBlank()) {
                throw new IllegalArgumentException("optic.business.metrics[" + name + "].pointcut must not be blank");
            }
            if (type == BusinessMetricType.GAUGE) {
                throw new IllegalArgumentException("optic.business.metrics[" + name
                        + "].type must be counter or timer; use OpticMetrics for gauges");
            }
            tags = Map.copyOf(tags);
        }
    }

    /**
     * Signal buffer settings.
     *
     * @param httpCapacity Maximum buffered HTTP measurements between flushes.
     * @param spanCapacity Maximum buffered spans between flushes.
     * @param logCapacity Maximum buffered log events between flushes.
     */
    public record Buffer(
            @DefaultValue("20000") int httpCapacity,
            @DefaultValue("40000") int spanCapacity,
            @DefaultValue("10000") int logCapacity) {

        public Buffer {
            requirePositive(httpCapacity, "optic.buffer.http-capacity");
            requirePositive(spanCapacity, "optic.buffer.span-capacity");
            requirePositive(logCapacity, "optic.buffer.log-capacity");
        }
    }

    /**
     * Store settings.
     *
     * @param type Store implementation.
     */
    public record Store(@DefaultValue("MEMORY") StoreType type) {}

    /** Store implementations. */
    public enum StoreType {
        /** Bounded in-memory store inside the application. */
        MEMORY
    }

    /**
     * Built-in UI settings.
     *
     * @param enabled Whether the UI is served.
     * @param path Base path of the UI; must start with "/".
     * @param access Who may open the UI.
     * @param role Role required when access is "role".
     */
    public record Ui(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("/optic") String path,
            @DefaultValue("LOCALHOST") UiAccess access,
            @DefaultValue("OPTIC") String role) {

        public Ui {
            if (!path.startsWith("/") || path.length() < 2 || path.endsWith("/")) {
                throw new IllegalArgumentException(
                        "optic.ui.path must start with '/', not end with '/' and not be '/' but was '" + path + "'");
            }
        }
    }

    /**
     * Settings for receiving data from other services.
     *
     * @param enabled Whether this Optic accepts data from services whose optic.url points to it.
     */
    public record Ingest(@DefaultValue("true") boolean enabled) {}

    /** Who may open the UI (LLD §11). */
    public enum UiAccess {
        /** Only loopback clients; behaves like {@link #ROLE} when Spring Security is present. */
        LOCALHOST,
        /** Requires Spring Security and the configured role. */
        ROLE,
        /** Anyone who can reach the application. */
        ANY,
        /** UI not registered. */
        DISABLED
    }

    /**
     * Redaction settings.
     *
     * @param attributePatterns Regular expression; span attributes whose key matches are replaced with "***".
     */
    public record Redact(
            @DefaultValue("(?i).*(password|secret|token|authorization|cookie).*")
            String attributePatterns) {}

    private static boolean isHttpAddress(URI url) {
        return url.getHost() != null
                && url.getQuery() == null
                && url.getFragment() == null
                && ("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()));
    }

    private static void requirePositive(Duration value, String name) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireNotNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
    }
}
