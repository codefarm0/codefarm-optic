package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.api.OpticMetrics;
import in.codefarm.optic.autoconfigure.ingest.OpticIngestController;
import in.codefarm.optic.autoconfigure.logging.OpticLogbackInstaller;
import in.codefarm.optic.collect.component.ComponentEligibility;
import in.codefarm.optic.collect.http.HttpRecorder;
import in.codefarm.optic.collect.trace.OpticSpanExporter;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.query.ConfigEntry;
import in.codefarm.optic.query.ConfigReport;
import in.codefarm.optic.query.ConfigReportSource;
import in.codefarm.optic.query.FeatureStatus;
import in.codefarm.optic.query.SkippedComponent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.util.ClassUtils;

/**
 * Knows which Optic features are running. Feeds the Config page, logs one INFO line per skipped feature and the
 * startup banner (LLD §12.2).
 */
public final class OpticStatusReporter implements ConfigReportSource, ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(OpticStatusReporter.class);
    private static final String REACTIVE_CONTEXT =
            "org.springframework.boot.web.context.reactive.ReactiveWebApplicationContext";
    private static final String LOGBACK = "ch.qos.logback.classic.LoggerContext";
    private static final Set<String> NOT_IN_BANNER = Set.of("components", "ui", "ingest", "store");
    private static final String UI_CONTROLLER = "opticOverviewController";

    private final OpticProperties properties;
    private final ApplicationContext context;
    private final InstanceIdentity identity;

    public OpticStatusReporter(OpticProperties properties, ApplicationContext context, InstanceIdentity identity) {
        this.properties = properties;
        this.context = context;
        this.identity = identity;
    }

    @Override
    public ConfigReport report() {
        return new ConfigReport(features(), properties(), skippedComponents());
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (event.getApplicationContext() != context) {
            return;
        }
        List<FeatureStatus> features = features();
        features.stream()
                .filter(feature -> !feature.active())
                .forEach(feature -> log.info("Optic {} disabled: {}", feature.name(), feature.detail()));
        int skipped = skippedComponents().size();
        if (skipped > 0) {
            log.info("Optic request paths leave out {} component classes; the Config page lists them", skipped);
        }
        log.info(banner(features));
        if (isSender() && !context.getEnvironment().containsProperty("spring.application.name")) {
            log.warn(
                    "Optic shows this service as '{}'; set spring.application.name to tell services apart",
                    identity.current().application());
        }
    }

    List<FeatureStatus> features() {
        List<FeatureStatus> collected = List.of(http(), traces(), components(), logs(), business());
        return isSender()
                ? collected
                : Stream.concat(collected.stream(), Stream.of(ui(), ingest(), store()))
                        .toList();
    }

    private boolean isSender() {
        return properties.url() != null;
    }

    String banner(List<FeatureStatus> features) {
        if (isSender()) {
            return "Optic sends data to " + properties.url() + " (no local dashboard)";
        }
        String active = features.stream()
                .filter(FeatureStatus::active)
                .map(FeatureStatus::name)
                .filter(name -> !NOT_IN_BANNER.contains(name))
                .collect(Collectors.joining(", "));
        String collected = active.isEmpty() ? "no collectors" : active;
        String store = "store=" + properties.store().type().name().toLowerCase(Locale.ROOT);
        if (context.containsBean(UI_CONTROLLER)) {
            String contextPath = context.getEnvironment().getProperty("server.servlet.context-path", "");
            return "Optic ready at http://localhost:" + identity.current().port() + contextPath
                    + properties.ui().path() + " (" + collected + "; " + store + ")";
        }
        return "Optic ready, UI off (" + collected + "; " + store + ")";
    }

    private FeatureStatus http() {
        if (!properties.http().enabled()) {
            return off("http metrics", "optic.http.enabled=false");
        }
        if (hasBean(HttpRecorder.class)) {
            return on("http metrics", "Spring MVC server observations");
        }
        return off("http metrics", isReactive() ? "WebFlux is not supported in v1" : "not a servlet web application");
    }

    private FeatureStatus traces() {
        if (!properties.traces().enabled()) {
            return off("traces", "optic.traces.enabled=false");
        }
        if (hasBean(OpticSpanExporter.class)) {
            String sampling = context.getEnvironment().getProperty("management.tracing.sampling.probability", "?");
            return on("traces", "OpenTelemetry span exporter, sampling probability " + sampling);
        }
        return off("traces", "OpenTelemetry SDK is not on the classpath");
    }

    private FeatureStatus components() {
        if (!properties.traces().components().enabled()) {
            return off("components", "optic.traces.components.enabled=false");
        }
        ComponentEligibility eligibility =
                context.getBeanProvider(ComponentEligibility.class).getIfAvailable();
        if (eligibility != null && hasBean(OpticSpanExporter.class)) {
            return on(
                    "components",
                    eligibility.traced() + " traced, " + eligibility.skipped().size() + " skipped");
        }
        return off("components", "needs traces and Micrometer Tracing");
    }

    private List<SkippedComponent> skippedComponents() {
        ComponentEligibility eligibility =
                context.getBeanProvider(ComponentEligibility.class).getIfAvailable();
        return eligibility == null
                ? List.of()
                : eligibility.skipped().entrySet().stream()
                        .map(entry -> new SkippedComponent(entry.getKey(), entry.getValue()))
                        .toList();
    }

    private FeatureStatus logs() {
        if (!properties.logs().enabled()) {
            return off("logs", "optic.logs.enabled=false");
        }
        if (!ClassUtils.isPresent(LOGBACK, context.getClassLoader())) {
            return off("logs", "Logback is not on the classpath (Log4j2 is not supported in v1)");
        }
        if (context.getBeanProvider(OpticLogbackInstaller.class).getIfAvailable() instanceof OpticLogbackInstaller i
                && i.isAttached()) {
            return on(
                    "logs",
                    "Logback appender, minimum level " + properties.logs().minLevel());
        }
        return off("logs", "Logback is not the active logging system");
    }

    private FeatureStatus business() {
        if (!properties.business().enabled()) {
            return off("business", "optic.business.enabled=false");
        }
        if (hasBean(OpticMetrics.class)) {
            int rules = properties.business().metrics().size();
            return on("business", rules + " config rule" + (rules == 1 ? "" : "s") + ", OpticMetrics, annotations");
        }
        return off("business", "Optic core is disabled");
    }

    private FeatureStatus ui() {
        OpticProperties.Ui ui = properties.ui();
        if (!ui.enabled()) {
            return off("ui", "optic.ui.enabled=false");
        }
        if (ui.access() == OpticProperties.UiAccess.DISABLED) {
            return off("ui", "optic.ui.access=DISABLED");
        }
        if (context.containsBean(UI_CONTROLLER)) {
            return on("ui", ui.path() + ", access " + ui.access().name().toLowerCase(Locale.ROOT));
        }
        return off(
                "ui",
                isReactive()
                        ? "WebFlux is not supported in v1"
                        : "needs a servlet web application with optic-ui and Thymeleaf on the classpath");
    }

    private FeatureStatus ingest() {
        if (!properties.ingest().enabled()) {
            return off("ingest", "optic.ingest.enabled=false");
        }
        if (hasBean(OpticIngestController.class)) {
            return on(
                    "ingest",
                    properties.token() == null
                            ? "other services on this machine may send data"
                            : "services with the optic.token may send data");
        }
        return off("ingest", isReactive() ? "WebFlux is not supported in v1" : "not a servlet web application");
    }

    private FeatureStatus store() {
        return on("store", properties.store().type().name().toLowerCase(Locale.ROOT));
    }

    private List<ConfigEntry> properties() {
        List<ConfigEntry> entries = new ArrayList<>();
        add(entries, "optic.enabled", properties.enabled());
        add(entries, "optic.token", properties.token() == null ? "none" : "set");
        add(entries, "optic.flush-interval", properties.flushInterval());
        OpticProperties.Metrics metrics = properties.metrics();
        add(entries, "optic.metrics.resolution", metrics.resolution());
        add(entries, "optic.metrics.retention", metrics.retention());
        add(entries, "optic.metrics.max-series", metrics.maxSeries());
        add(entries, "optic.metrics.max-connections", metrics.maxConnections());
        add(entries, "optic.http.enabled", properties.http().enabled());
        add(entries, "optic.http.exclude-actuator", properties.http().excludeActuator());
        OpticProperties.Traces traces = properties.traces();
        add(entries, "optic.traces.enabled", traces.enabled());
        add(entries, "optic.traces.max-traces", traces.maxTraces());
        add(entries, "optic.traces.max-spans-per-trace", traces.maxSpansPerTrace());
        add(entries, "optic.traces.keep-errors", traces.keepErrors());
        add(entries, "optic.traces.keep-slowest", traces.keepSlowest());
        add(
                entries,
                "optic.traces.response-header",
                traces.responseHeader() == null ? "none" : traces.responseHeader());
        OpticProperties.Components components = traces.components();
        add(entries, "optic.traces.components.enabled", components.enabled());
        add(
                entries,
                "optic.traces.components.packages",
                components.packages().isEmpty() ? "application packages" : String.join(", ", components.packages()));
        add(entries, "optic.traces.components.max-per-trace", components.maxPerTrace());
        OpticProperties.Logs logs = properties.logs();
        add(entries, "optic.logs.enabled", logs.enabled());
        add(entries, "optic.logs.min-level", logs.minLevel());
        add(entries, "optic.logs.buffer-size", logs.bufferSize());
        add(entries, "optic.logs.mdc-trace-id-key", logs.mdcTraceIdKey());
        add(entries, "optic.logs.mdc-span-id-key", logs.mdcSpanIdKey());
        add(entries, "optic.business.enabled", properties.business().enabled());
        add(entries, "optic.business.max-tag-values", properties.business().maxTagValues());
        properties
                .business()
                .metrics()
                .forEach(rule -> add(
                        entries,
                        "optic.business.metrics[" + rule.name() + "]",
                        rule.type().name().toLowerCase(Locale.ROOT) + " · " + rule.pointcut()));
        OpticProperties.Buffer buffer = properties.buffer();
        add(entries, "optic.buffer.http-capacity", buffer.httpCapacity());
        add(entries, "optic.buffer.span-capacity", buffer.spanCapacity());
        add(entries, "optic.buffer.log-capacity", buffer.logCapacity());
        add(entries, "optic.store.type", properties.store().type());
        add(entries, "optic.ui.path", properties.ui().path());
        add(entries, "optic.ui.access", properties.ui().access());
        add(entries, "optic.ui.role", properties.ui().role());
        add(entries, "optic.ingest.enabled", properties.ingest().enabled());
        add(entries, "optic.redact.attribute-patterns", properties.redact().attributePatterns());
        return entries;
    }

    private boolean hasBean(Class<?> type) {
        return context.getBeanNamesForType(type, false, false).length > 0;
    }

    private boolean isReactive() {
        return ClassUtils.isPresent(REACTIVE_CONTEXT, context.getClassLoader())
                && ClassUtils.resolveClassName(REACTIVE_CONTEXT, context.getClassLoader())
                        .isInstance(context);
    }

    private static void add(List<ConfigEntry> entries, String key, Object value) {
        String text = value instanceof Duration duration ? format(duration) : String.valueOf(value);
        entries.add(new ConfigEntry(key, text));
    }

    /** Durations in the same style users write them in YAML, e.g. {@code 10s}, {@code 1h}, {@code 1500ms}. */
    static String format(Duration duration) {
        long millis = duration.toMillis();
        if (millis % 3_600_000 == 0) {
            return millis / 3_600_000 + "h";
        }
        if (millis % 60_000 == 0) {
            return millis / 60_000 + "m";
        }
        if (millis % 1000 == 0) {
            return millis / 1000 + "s";
        }
        return millis + "ms";
    }

    private static FeatureStatus on(String name, String detail) {
        return new FeatureStatus(name, true, detail);
    }

    private static FeatureStatus off(String name, String reason) {
        return new FeatureStatus(name, false, reason);
    }
}
