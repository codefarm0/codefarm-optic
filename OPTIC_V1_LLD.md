# Codefarm Optic — v1 Low-Level Design

> **Trace it. Fix it. Ship it.**
> An embedded observability starter for Spring Boot: add one dependency, open `/optic`, see throughput, latency, errors, logs, traces and business metrics for your app.

> **Status:** v1 is implemented and released as `0.1.0` on Maven Central. Where the build differs from the original
> plan, this document now describes what was built and points to the decision in `docs/DECISIONS.md` (D-nnn).
> For a shorter as-built tour, see `docs/ARCHITECTURE.md`.

This document is the implementation spec for v1. It is written to be handed to Claude Code (or any engineer) as the single source of truth. Where something is not specified here, choose the simplest option that keeps the v2 extension points (shared stores, standalone server) intact, and leave a `// DECISION:` comment explaining the choice.

---

## 0. Instructions for the implementer (Claude Code)

1. Build in the milestone order in §15. Each milestone must compile, pass its tests and leave the sample app runnable before moving on.
2. Keep it small. No Lombok, no reflection tricks, no custom annotation processors, no extra frameworks beyond those listed in §2.
3. Verify every Spring Boot 4.2 artifact name, auto-configuration class name and package against the Boot 4.2 reference docs before using it. Boot 4 modularised its auto-configuration, and several packages moved from Boot 3. If a name in this doc is wrong, use the correct one and note it in `docs/DECISIONS.md`.
4. Never add blocking I/O, locks held across I/O, or unbounded collections on the request path.
5. Every public type in `optic-core` SPI packages gets Javadoc. Everything else: code should read without comments.
6. When this spec and reality conflict (an API doesn't exist, a hook behaves differently), stop, write the conflict in `docs/DECISIONS.md`, pick the closest equivalent, and continue.

---

## 1. Scope

### 1.1 v1 goals

| # | Capability | Source of data |
|---|---|---|
| 1 | Throughput (req/s, per endpoint and total) | Micrometer `Observation` for `http.server.requests` |
| 2 | Latency (p50 / p95 / p99, per endpoint and total) | Same observation, recorded into Optic histograms |
| 3 | Error rate (5xx and unhandled exceptions, per endpoint, by exception type) | Same observation |
| 4 | Logs (recent, searchable, correlated with traceId) | Logback appender |
| 5 | Traces (recent traces, span waterfall) | OpenTelemetry `SpanExporter` |
| 6 | Custom business metrics (config-driven, annotation-driven, programmatic) | Micrometer `MeterRegistry` + AOP |
| 7 | Built-in UI at `/optic` (Thymeleaf + HTMX) | Query services |

### 1.2 v1 constraints

- **Embedded mode only.** The UI and the data live inside the host app.
- **In-memory store only.** The SPI must already support multiple instances (every record carries an `InstanceId`; queries take an instance filter).
- **Spring MVC (servlet) only.** WebFlux apps: Optic logs one INFO line and disables HTTP metrics and the UI; logs, traces and business metrics still work.
- **Logback only** for log capture. Log4j2: log capture disabled with one INFO line.

### 1.3 Non-goals for v1 (but don't block them)

- Redis or JDBC stores (v2), standalone `optic-server` (v2), OTLP ingest (v3), alerting, dashboards editing, auth beyond §11.

---

## 2. Technical baseline

| Item | Choice |
|---|---|
| Java | 21 (`--release 21`; any newer JDK can build it, D-003) |
| Spring Boot | 4.2.x (latest patch) — 4.2.0 GA, see `docs/DECISIONS.md` D-001. |
| Build | Gradle multi-project, **Kotlin DSL** (`*.gradle.kts`), Gradle Wrapper committed, version catalog in `gradle/libs.versions.toml`, shared conventions in an included `build-logic/` build |
| Group id | `in.codefarm.optic` |
| Base package | `in.codefarm.optic` |
| Null-safety | JSpecify `@NullMarked` on every package (`package-info.java`), `@Nullable` where needed |
| UI | Thymeleaf (server-side), HTMX 2.x (vendored, no CDN), uPlot 1.6.x (vendored) |
| Tests | JUnit Jupiter 6, AssertJ, Spring Boot test, `ApplicationContextRunner`, MockMvc |
| Formatting | Spotless with Palantir Java Format, enforced by `./gradlew build` (D-004) |

Boot 4.2 starters used (verified in the 4.2.0 BOM, D-001):

- `spring-boot-starter-webmvc` (host app provides; optional in Optic)
- `spring-boot-starter-actuator`
- `spring-boot-starter-opentelemetry`
- `spring-boot-starter-thymeleaf`
- `spring-boot-starter-aspectj`
- `spring-boot-starter-security` (optional, only detected)

---

## 3. Module layout

```
codefarm-optic/
├── settings.gradle.kts             (includeBuild("build-logic"), include all modules)
├── build.gradle.kts                (root: applies optic.root-conventions)
├── gradle/libs.versions.toml       (version catalog)
├── gradlew, gradlew.bat, gradle/wrapper/
├── build-logic/                    convention plugins: optic.java-conventions, optic.java-library, optic.root-conventions
├── optic-core/                      domain, SPI, in-memory stores, collectors, query services
├── optic-spring-boot/               auto-configuration module (Boot naming: `acme-spring-boot`): @AutoConfiguration classes, properties, conditions
├── optic-ui/                        controllers, Thymeleaf templates, static assets
├── optic-spring-boot-starter/       no code: `java-library` with `api` deps on core + autoconfigure + ui + required Boot starters
├── optic-sample-app/                demo app with orders/payments endpoints and load generator
├── .github/workflows/              ci.yml (./gradlew build), release.yml (v* tag → Maven Central)
├── LICENSE, CHANGELOG.md, README.md
└── docs/
    ├── ARCHITECTURE.md              as-built architecture tour
    ├── DECISIONS.md
    ├── CONFIGURATION.md             generated from properties metadata + hand-written examples
    └── ui/Codefarm Optic UX.html    visual design source
```

### 3.1 Dependency rules (enforce with ArchUnit test in `optic-spring-boot`)

- `optic-core` → Micrometer (observation, core), OpenTelemetry SDK trace API, Logback classic (optional), Spring Context, Spring AOP (optional). **No** Spring Web, **no** Thymeleaf, **no** Spring Boot autoconfigure.
- `optic-ui` → `optic-core`, Spring Web MVC, Thymeleaf. Talks **only** to `in.codefarm.optic.query..` types.
- `optic-spring-boot` → `optic-core`, `optic-ui` (optional), Spring Boot autoconfigure.
- Nothing depends on `optic-sample-app`.
- Inside `optic-core`: `collect..` may depend on `store.spi..` and `model..`; `query..` may depend on `store.spi..` and `model..`; `store.memory..` depends on `store.spi..` and `model..`. `collect` and `query` never depend on each other.

### 3.2 Gradle build conventions

- **BOM, not the Boot plugin, for libraries.** Library modules apply `java-library` and import `platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES)` (or the `spring-boot-dependencies` BOM from the catalog). Only `optic-sample-app` applies `org.springframework.boot`, so library jars stay plain jars (no boot jar).
- **"Optional" dependencies** (Logback, Spring AOP, `optic-ui` in autoconfigure, Spring Security, Thymeleaf where only detected): declare as `compileOnly` and repeat as `testImplementation` so tests can exercise both presence and absence. Do not leak them via `api`.
- `api` vs `implementation`: types that appear in a module's public signatures go in `api`; everything else `implementation`.
- Java level: `options.release = 21` in the convention plugin rather than a strict toolchain (D-003); `-parameters` compiler flag on (needed for SpEL `#args`/param names).
- Configuration metadata: `annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")` in `optic-spring-boot`.
- Spotless via the `com.diffplug.spotless` Gradle plugin in the convention plugin; `check` depends on `spotlessCheck`.
- Publishing: `com.vanniktech.maven.publish` in the library convention plugin publishes signed jars, sources and Javadoc jars to Maven Central; optional deps are omitted from the POM (D-015).
- `./gradlew build` is the single CI entry point.

### 3.3 Starter

`optic-spring-boot-starter` declares (`api`): `optic-core`, `optic-spring-boot`, `optic-ui`, `spring-boot-starter-actuator`, `spring-boot-starter-opentelemetry`, `spring-boot-starter-thymeleaf`, `spring-boot-starter-aspectj`. It does **not** pull in `spring-boot-starter-webmvc` (the host app chooses its web stack).

---

## 4. Package structure

### 4.1 optic-core

```
in.codefarm.optic
├── model/                 records shared by every layer
├── store/spi/             MetricStore, TraceStore, LogStore, InstanceRegistry, queries
├── store/memory/          in-memory implementations
├── collect/
│   ├── http/              HttpRecorder (the MVC handler + predicate live in optic-spring-boot, D-006)
│   ├── trace/             OpticSpanExporter, SpanMapper
│   ├── log/               OpticLogbackAppender, LogEventMapper
│   ├── business/          BusinessMetricRegistrar, ConfigDrivenMetricInterceptor, BusinessMeterSampler
│   └── buffer/            SignalBuffer, SignalFlusher, Signal (sealed)
├── histogram/             LatencyHistogram, HistogramBuckets, Percentiles
├── instance/              InstanceIdentity, InstanceHeartbeat
├── query/                 OverviewQuery, EndpointQuery, TraceQuery, LogQuery, BusinessMetricQuery (D-011),
│                          InstanceQuery, ConfigReport + view records, TimeRange, InstanceScope (D-009)
└── api/                   OpticMetrics (programmatic business metric API for users)
```

### 4.2 optic-spring-boot

```
in.codefarm.optic.autoconfigure
├── OpticProperties                     (@ConfigurationProperties("optic"))
├── OpticCoreAutoConfiguration          stores, buffer, flusher, instance identity
├── OpticHttpAutoConfiguration          observation handler, predicate (servlet only)
├── OpticTracingAutoConfiguration       span exporter
├── OpticLoggingAutoConfiguration       logback appender
├── OpticBusinessAutoConfiguration      config rules, sampler, OpticMetrics bean
├── OpticUiAutoConfiguration            controllers, resource handler, security filter chain
├── OpticEnvironmentPostProcessor       sensible defaults (§12.3)
├── OpticFlusherLifecycle               SmartLifecycle: starts the flusher, final flush on shutdown
├── OpticSelfMetrics                    optic.* self-metrics (MeterBinder)
├── OpticStatusReporter                 startup banner, skipped-feature lines, Config page report
├── http/                               OpticHttpObservationHandler, OpticObservationPredicate (D-006)
├── logging/                            OpticLogbackInstaller (attach / re-attach the appender)
└── ui/                                 OpticUiWebMvcConfigurer, OpticLocalhostAccessFilter, access conditions
```

Register all auto-configurations in `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`. Register the environment post-processor in `META-INF/spring.factories` under the Boot 4 key `org.springframework.boot.EnvironmentPostProcessor`.

### 4.3 optic-ui

```
in.codefarm.optic.ui
├── web/          OverviewController, EndpointsController, TracesController, LogsController,
│                 BusinessController, InstancesController, ConfigController, SeriesApiController
├── view/         UiSettings, UiContext (links, asset URLs), Formatters (durations, rates)
└── resources/
    ├── templates/optic/        layout.html, overview.html, endpoints.html, endpoint.html,
    │                           traces.html, trace.html, trace-missing.html, logs.html,
    │                           business.html, instances.html, config.html,
    │                           fragments/controls.html, fragments/business-card.html
    └── optic-static/           css/optic.css, js/htmx.min.js, js/uplot.min.js,
                                css/uplot.min.css, js/optic.js, fonts/, licenses/
```

Templates live under `templates/optic/` so they never clash with the host app's templates. Static assets are served by a dedicated resource handler at `{ui.path}/assets/**` mapped to `classpath:/optic-static/` (not through the host's `/static`).

---

## 5. Domain model (`in.codefarm.optic.model`)

All are Java `record`s, immutable, validated in compact constructors.

```java
public record InstanceId(String application, String host, int port, Instant startedAt) {
    public String key() { return application + "@" + host + ":" + port; }
}

public record InstanceInfo(InstanceId id, @Nullable String version, Instant lastHeartbeat) {}

public record EndpointKey(String method, String route) {}           // route = path pattern, e.g. /api/orders/{id}

public enum Outcome { SUCCESS, CLIENT_ERROR, SERVER_ERROR }

/** One time bucket of HTTP data for one endpoint on one instance. */
public record HttpBucket(
        InstanceId instance,
        EndpointKey endpoint,
        Instant bucketStart,
        long count,
        long clientErrors,
        long serverErrors,
        Map<String, Long> exceptions,        // exception simple class name -> count
        LatencyHistogram latency) {}

public record SpanRecord(
        String traceId, String spanId, @Nullable String parentSpanId,
        String name, SpanKind kind, InstanceId instance,
        Instant start, Duration duration,
        SpanStatus status, @Nullable String errorType, @Nullable String errorMessage,
        Map<String, String> attributes) {}                 // max 32 attrs, values max 256 chars

public enum SpanKind { SERVER, CLIENT, INTERNAL, PRODUCER, CONSUMER }
public enum SpanStatus { OK, ERROR, UNSET }

public record LogRecord(
        Instant timestamp, InstanceId instance, LogLevel level, String logger, String thread,
        String message,                                    // max 4 KB
        @Nullable String traceId, @Nullable String spanId,
        @Nullable String errorType, @Nullable String stackTraceHead) {}  // first 20 lines

public enum LogLevel { TRACE, DEBUG, INFO, WARN, ERROR }

public enum BusinessMetricType { COUNTER, GAUGE, TIMER }

public record BusinessSample(
        InstanceId instance, String name, BusinessMetricType type,
        Map<String, String> tags, Instant bucketStart,
        double value,                                      // counter: delta in bucket; gauge: last value; timer: count
        @Nullable LatencyHistogram timing) {}              // timer only
```

### 5.1 LatencyHistogram (`in.codefarm.optic.histogram`)

Mergeable, fixed-boundary histogram. **Never store computed percentiles**; compute at query time so that merging across buckets and instances is exact for the bucket resolution.

- Boundaries (milliseconds, upper-inclusive): `1, 2, 5, 10, 20, 50, 75, 100, 150, 200, 300, 500, 750, 1000, 1500, 2000, 3000, 5000, 10000, +Inf` (20 buckets). Defined once in `HistogramBuckets`.
- Mutable writer used only inside the collector (`LatencyHistogram.Recorder`, backed by `LongAdder[]`); immutable snapshot `LatencyHistogram` (`long[] counts`, `long totalCount`, `long sumMicros`, `long maxMicros`).
- `LatencyHistogram merge(LatencyHistogram other)`.
- `Percentiles.of(histogram, 0.5, 0.95, 0.99)` → linear interpolation inside the target bucket; the `+Inf` bucket reports `max`.

---

## 6. Store SPI (`in.codefarm.optic.store.spi`)

Split by signal. Each store is written to only by the flusher and read only by query services.

```java
public interface MetricStore {
    void writeHttp(List<HttpBucket> buckets);
    void writeBusiness(List<BusinessSample> samples);
    List<HttpBucket> queryHttp(HttpQuery query);
    List<BusinessSample> queryBusiness(BusinessQuery query);
}

public interface TraceStore {
    void write(List<SpanRecord> spans);
    List<TraceSummary> findTraces(TraceSearch search);
    Optional<TraceDetail> findTrace(String traceId);
}

public interface LogStore {
    void write(List<LogRecord> records);
    LogPage find(LogSearch search);
}

public interface InstanceRegistry {
    void heartbeat(InstanceInfo info);
    List<InstanceInfo> activeInstances(Duration maxSilence);
}
```

Query/search records (same package):

```java
public record InstanceFilter(@Nullable String instanceKey) {      // null = all instances
    public static InstanceFilter all() { return new InstanceFilter(null); }
}

public record HttpQuery(InstanceFilter instances, Instant from, Instant to,
                        @Nullable EndpointKey endpoint) {}

public record BusinessQuery(InstanceFilter instances, Instant from, Instant to,
                            @Nullable String name) {}

public record TraceSearch(InstanceFilter instances, Instant from, Instant to,
                          @Nullable String route, @Nullable Duration minDuration,
                          boolean errorsOnly, int limit) {}

public record TraceSummary(String traceId, String rootName, @Nullable String route, Instant start,
                           Duration duration, SpanStatus status, int spanCount, InstanceId instance) {}

public record TraceDetail(TraceSummary summary, List<SpanRecord> spans) {}   // spans sorted by start

public record LogSearch(InstanceFilter instances, @Nullable LogLevel minLevel, @Nullable String text,
                        @Nullable String traceId, @Nullable Instant before, int limit) {}

public record LogPage(List<LogRecord> records, @Nullable Instant nextBefore) {}
```

**Contract notes for v2 store authors** (document in Javadoc):
- Writes are batched, called from a single flusher thread, must not throw for transient failures (log + drop + increment `optic.store.write.failures`).
- `queryHttp` returns raw buckets; aggregation happens in query services, so every store gets correct cross-instance percentiles for free.
- Stores own retention.

---

## 7. In-memory stores (`in.codefarm.optic.store.memory`)

### 7.1 InMemoryMetricStore

- Structure: `ConcurrentHashMap<SeriesKey, BucketRing<HttpBucket>>` where `SeriesKey = (instanceKey, EndpointKey)`.
- `BucketRing<T>`: fixed array of `retention / resolution` slots (default 1h / 10s = 360). Slot index = `(bucketStart.epochSecond / resolution) % size`. On write, if the slot holds an older bucket start, overwrite; if the same start, merge.
- Business samples: same ring structure keyed by `(instanceKey, name, sortedTags)`.
- Max series cap: `optic.metrics.max-series` (default 500). When exceeded, new series are dropped and `optic.store.series.dropped` is incremented; log one WARN per minute at most.
- Thread-safety: per-ring `synchronized` writes (single writer thread anyway); reads copy the slot array.

### 7.2 InMemoryTraceStore

- `LinkedHashMap<String, TraceEntry>` in access-order=false, guarded by a `ReentrantReadWriteLock`.
- `TraceEntry` holds up to `optic.traces.max-spans-per-trace` (default 200) spans plus a lazily computed `TraceSummary`.
- Cap: `optic.traces.max-traces` (default 1000). Eviction: oldest first, **but** a separate reservoir keeps the most recent `optic.traces.keep-errors` (default 200) error traces and the `optic.traces.keep-slowest` (default 50) slowest traces of the retention window, so the interesting traces survive bursts.
- Root detection: span with `parentSpanId == null` or whose parent is not in the trace.

### 7.3 InMemoryLogStore

- Ring buffer of `optic.logs.buffer-size` (default 10,000) `LogRecord`s, newest first iteration.
- Secondary index: `Map<String traceId, IntList positions>` bounded by the ring (cleaned on overwrite).
- Text search: case-insensitive `contains` over message and logger; fine at 10k records.

### 7.4 InMemoryInstanceRegistry

- `ConcurrentHashMap<String, InstanceInfo>`. In v1 holds exactly the local instance.

---

## 8. Collectors (`in.codefarm.optic.collect`)

All collectors write **only** to `SignalBuffer`. They never touch stores.

### 8.1 SignalBuffer and SignalFlusher

```java
public sealed interface Signal permits HttpSignal, SpanSignal, LogSignal {}
record HttpSignal(EndpointKey endpoint, long durationNanos, int status,
                  @Nullable String exceptionType, long epochMillis) implements Signal {}
record SpanSignal(SpanRecord span) implements Signal {}
record LogSignal(LogRecord record) implements Signal {}
```

- `SignalBuffer`: three bounded `ArrayBlockingQueue`s (http, span, log), capacities from properties (default 20,000 / 10,000 / 10,000). `offer()` only; on full, drop and increment a `LongAdder` dropped counter per signal type. Never blocks.
- **HTTP aggregation happens before the store:** `SignalFlusher` drains `HttpSignal`s into an `HttpAggregator` keyed by `(EndpointKey, bucketStart)` with a `LatencyHistogram.Recorder`, then emits `HttpBucket`s for buckets that are complete or at flush time. (Partial buckets are written and merged by the store on the next flush; stores must merge same-start buckets.)
- `SignalFlusher`: one daemon platform thread from a `ScheduledExecutorService`, period `optic.flush-interval` (default 2s). Each run: drain up to N per queue, aggregate, write batches to stores, sample business meters (§8.5), heartbeat the instance. Exceptions are caught per store, logged at WARN (rate-limited), and counted.
- On shutdown (`OpticFlusherLifecycle.stop()`, a `SmartLifecycle`): run a final flush, then shut down.
- Self-metrics (registered into the host `MeterRegistry`, tag `optic.internal=true`): `optic.buffer.dropped{signal}`, `optic.buffer.size{signal}`, `optic.flush.duration`, `optic.store.write.failures{store}`, `optic.store.series`, `optic.store.series.dropped`, `optic.store.traces`, `optic.store.spans.dropped`, `optic.store.logs`, `optic.business.eval.failures{metric}`.

### 8.2 HTTP — `OpticHttpObservationHandler`

- Implements `ObservationHandler<ServerRequestObservationContext>` (Spring Framework `org.springframework.http.server.observation`). Registered as a bean; Boot adds `ObservationHandler` beans to the registry automatically (verified in Boot 4.2).
- `onStart`: put `System.nanoTime()` into the context under a private key.
- `onStop`:
  - `route` = `context.getPathPattern()`; if null → `"UNMAPPED"` (never use raw URI: cardinality).
  - `method` from the carrier request, `status` from the response (default 200 if missing; 500 if `context.getError() != null` and status < 400).
  - `exceptionType` = `context.getError()` simple class name; if that is null, the exception the `DispatcherServlet` resolved through an `@ExceptionHandler` (request attribute `DispatcherServlet.EXCEPTION_ATTRIBUTE`, D-008); else null.
  - Offer `HttpSignal`.
- `supportsContext`: `context instanceof ServerRequestObservationContext`.
- **Exclude Optic's own traffic and actuator:** `OpticObservationPredicate implements ObservationPredicate` returns `false` for server request contexts whose request URI starts with `optic.ui.path` (and, configurable, `management.endpoints.web.base-path`). This also stops Optic pages from creating traces.

### 8.3 Traces — `OpticSpanExporter`

- Implements `io.opentelemetry.sdk.trace.export.SpanExporter`. Exposed as a bean; Boot's OpenTelemetry auto-configuration adds every `SpanExporter` bean to its batch span processor (verified in Boot 4.2; see D-016).
- `export(Collection<SpanData>)`: map each with `SpanMapper` → `SpanRecord` (truncate attributes per §5), offer `SpanSignal`. Return `CompletableResultCode.ofSuccess()` always (dropping is not a failure).
- Coexists with OTLP exporters the user configures.

### 8.4 Logs — `OpticLogbackAppender`

- `extends AppenderBase<ILoggingEvent>`.
- Attached programmatically to the root logger by `OpticLoggingAutoConfiguration` (bean implementing `SmartInitializingSingleton`), and re-attached on `ApplicationEnvironmentPreparedEvent`/logging re-initialisation if Boot resets the `LoggerContext`. Idempotent: check by appender name `OPTIC`.
- Filters: level ≥ `optic.logs.min-level` (default INFO); skip Optic's own library loggers (`in.codefarm.optic.{api,autoconfigure,collect,histogram,instance,model,query,store,ui}`) to avoid feedback loops (D-018).
- Mapping: `traceId`/`spanId` from MDC keys `traceId` / `spanId` (configurable), `throwableProxy` → `errorType` + first 20 stack lines.
- `append()` must be allocation-light: map, offer, return. Never log from inside the appender.

### 8.5 Business metrics

Three ways to declare, one way to collect. Every business meter lives in the host `MeterRegistry` with tag `optic.business=true`, so it is also visible to Prometheus/OTLP if the app exports those.

**(a) Config-driven** (`optic.business.metrics[]`, see §12):

```yaml
optic:
  business:
    metrics:
      - name: orders.placed
        type: counter
        pointcut: "execution(* com.shop.order.OrderService.place(..))"
        when: "#result != null"              # optional SpEL, evaluated after return
        tags:
          channel: "#args[0].channel()"      # SpEL with #args, #result, #method
      - name: payment.duration
        type: timer
        pointcut: "execution(* com.shop.payment.PaymentClient.charge(..))"
        record-failures: true                # also counts thrown exceptions, tag outcome=error
```

- `BusinessMetricRegistrar` registers **one** `Advisor` bean: a `DefaultPointcutAdvisor` whose pointcut is a composite of one `AspectJExpressionPointcut` per rule (matches if any rule matches), with `ConfigDrivenMetricInterceptor` as advice. No advisor is registered when the rule list is empty. Invalid pointcut expressions fail startup with a message naming the rule.
- `ConfigDrivenMetricInterceptor implements MethodInterceptor`: for matching rules, proceed, then evaluate `when` and `tags` with a cached `SpelExpressionParser` + `MethodBasedEvaluationContext`. SpEL failures: count `optic.business.eval.failures{metric}` and skip the tag (value `"unknown"`), never fail the business call.
- Tag cardinality guard: max `optic.business.max-tag-values` (default 50) distinct values per tag per metric; further values collapse to `"other"`.

**(b) Annotations:** document and support Micrometer's `@Counted`, `@Timed`, `@Observed`. Optic marks them business metrics when they carry `extraTags = {"optic.business", "true"}`. Ensure Boot's annotation aspects are enabled (`management.observations.annotations.enabled=true` set as a default by §12.3).

**(c) Programmatic:** `OpticMetrics` bean:

```java
public interface OpticMetrics {
    Counter counter(String name, String... tags);
    Timer timer(String name, String... tags);
    <T> void gauge(String name, T obj, ToDoubleFunction<T> fn, String... tags);
}
```

Thin wrapper over `MeterRegistry` that adds `optic.business=true`.

**Collection — `BusinessMeterSampler`:** called by the flusher each `optic.metrics.resolution` (default 10s). Walks `meterRegistry.find(...).tag("optic.business","true")`, computes counter deltas (keeps last cumulative value per meter id), gauge last value, timer count + Optic histogram from the timer's snapshot (convert `HistogramSnapshot` where available; if the timer has no histogram, record count and mean only and set `timing` to a single-bucket histogram). Emits `BusinessSample`s to `MetricStore`.

### 8.6 Instance identity and heartbeat

- `InstanceIdentity` builds `InstanceId` from `spring.application.name` (default `application`), hostname (`InetAddress.getLocalHost().getHostName()`, fallback `unknown-host`), server port (from `WebServerInitializedEvent`; `-1` until known), and JVM start time.
- Version from `BuildProperties` if present.
- Flusher calls `InstanceRegistry.heartbeat()` every flush.

---

## 9. Query layer (`in.codefarm.optic.query`)

Pure Java services, no web types. Each returns view records ready for templates. All take a `TimeRange` (`from`, `to`, `step`) and an `InstanceFilter`.

| Service | Methods | Notes |
|---|---|---|
| `OverviewQuery` | `overview(range, instances)` → `OverviewView` | totals, p50/p95/p99, error rate, series for sparklines, top 5 slow, top 5 failing, instance count |
| `EndpointQuery` | `list(range, instances, sort)` → `List<EndpointRow>`; `detail(endpoint, range, instances)` → `EndpointDetailView` | detail includes latency/throughput/error series, status breakdown, top exceptions, 10 slowest trace ids |
| `TraceQuery` | `search(TraceSearch)`; `detail(traceId)` → `TraceView` | `TraceView` precomputes waterfall offsets (% of root duration), depth per span, and links to logs |
| `LogQuery` | `search(LogSearch)` → `LogPage` | |
| `BusinessMetricQuery` (D-011) | `list(range, instances)` → `List<BusinessCard>`; `series(name, range, instances)` | |
| `InstanceQuery` | `list()` → `List<InstanceRow>` | |

Aggregation rules:
- Re-bucket raw buckets to the requested `step` (5m → 10s, 15m → 30s, 1h → 1m, 24h → 10m; 24h only shows data within retention).
- Throughput = `count / stepSeconds`. Error rate = `serverErrors / count` (client errors shown separately).
- Percentiles always from merged histograms.

---

## 10. UI (`optic-ui`)

### 10.1 Routes

Base path `optic.ui.path` (default `/optic`). All GET.

| Route | View | Fragment refresh |
|---|---|---|
| `/optic` | Overview | `/optic/fragments/overview-kpis`, `/optic/fragments/overview-tables` every 5s |
| `/optic/endpoints` | Endpoints table (sortable by rpm, p95, error %) | table every 5s |
| `/optic/endpoints/detail?method=&route=` | Endpoint detail | charts every 10s |
| `/optic/traces` | Trace search (filters: route, min duration, errors only) | list every 10s (pausable) |
| `/optic/traces/{traceId}` | Trace detail: waterfall, selected span panel, correlated logs | none |
| `/optic/logs` | Live tail with level filter, text search, traceId filter | every 3s, pausable |
| `/optic/business` | Business metric cards + series | every 10s |
| `/optic/instances` | Instances (single row in v1) | every 10s |
| `/optic/config` | Read-only effective Optic config and detected features | none |
| `/optic/api/series` | JSON for uPlot: `?metric=throughput|latency|errors|business&...` | — |

Common query params: `range` (`5m|15m|1h|24h`, default `15m`), `instance` (default all).

### 10.2 Rendering approach

- Full page = `layout.html` (sidebar, header with instance selector and range buttons) + page template.
- Live parts are HTMX fragments: `hx-get` + `hx-trigger="every 5s"` + `hx-swap="outerHTML"`. Pause toggles remove the trigger.
- Charts: `optic.js` reads `data-series-url` from a `<div class="chart">`, fetches JSON, renders uPlot, re-fetches on HTMX `htmx:afterSwap` of its container or every N seconds. Respects `prefers-reduced-motion` (no animated transitions).
- Trace waterfall: pure HTML/CSS bars (`left`/`width` %) computed by `TraceQuery`, no JS required. Clicking a span swaps the side panel via `hx-get="/optic/fragments/span?traceId=&spanId="`.
- No inline scripts beyond a tiny bootstrap (CSP-friendly). All assets local; no CDNs.

### 10.3 Visual design

Follow the UX canvas (Codefarm Optic UX):
- Fonts: Space Grotesk (headings), Inter (text), JetBrains Mono (paths, ids, logs). Vendor the WOFF2 files under `optic-static/fonts/` (all three are OFL; include their licence files). Fallback to system fonts.
- Colours: background `#F5F7FB`, surface `#FFFFFF`, ink `#0E1220`, muted `#5B6478`, line `#E4E8F1`, primary `#1F4FE0`, warning/error `#E8590C` / text `#B23A00`, success `#0B7A52`, dark panel `#0E1A3D`.
- Sidebar: logo + "by codefarm", nav, one-line tagline "Trace it. Fix it. Ship it." at the bottom. Footer: "Built by codefarm.in" linking to https://codefarm.in.
- Motion: cards rise in with a short stagger, chart lines draw on first render, bars grow, live dot pulses. All disabled under `prefers-reduced-motion: reduce`.
- Responsive: sidebar stacks above content under ~800px; tables scroll horizontally in their own box.
- Accessibility: real `<button>`/`<a>`, visible focus, 44px targets, 4.5:1 contrast.

### 10.4 Controllers

- One controller per page, constructor-injected query services, return template names prefixed `optic/`.
- Request mapping uses the configured path: register controllers through `OpticUiAutoConfiguration` with a `RequestMappingHandlerMapping` path prefix (`WebMvcConfigurer#configurePathMatch` → `addPathPrefix(uiPath, HandlerTypePredicate.forBasePackage("in.codefarm.optic.ui.web"))`), so controllers use relative mappings.
- Thymeleaf: rely on the host's Boot Thymeleaf auto-configuration. Do not register a second template engine.

---

## 11. Security

`optic.ui.access` (enum, default `LOCALHOST`):

| Value | Behaviour |
|---|---|
| `LOCALHOST` | If Spring Security is **absent**, a servlet filter on `{ui.path}/**` allows only loopback addresses (`127.0.0.1`, `::1`) and returns 403 otherwise. If Spring Security is **present**, behaves like `ROLE`. |
| `ROLE` | Requires Spring Security. Optic contributes a `SecurityFilterChain` with `securityMatcher("{ui.path}/**")`, `@Order(Ordered.HIGHEST_PRECEDENCE + 10)`, requiring role `optic.ui.role` (default `OPTIC`). If the app defines its own chain covering the path, theirs wins (document). |
| `ANY` | No restriction. Startup WARN: "Optic UI is open to all clients". |
| `DISABLED` | UI not registered. |

Never expose request bodies, headers, cookies or query strings in traces/logs captured by Optic beyond what the host app's own logs contain. Span attributes with keys matching `optic.redact.attribute-patterns` (default `(?i).*(password|secret|token|authorization|cookie).*`) are replaced with `***`.

---

## 12. Configuration

### 12.1 `OpticProperties` (record-based `@ConfigurationProperties("optic")`)

```yaml
optic:
  enabled: true
  flush-interval: 2s
  metrics:
    enabled: true
    resolution: 10s
    retention: 1h
    max-series: 500
  http:
    enabled: true
    exclude-actuator: true
  traces:
    enabled: true
    max-traces: 1000
    max-spans-per-trace: 200
    keep-errors: 200
    keep-slowest: 50
  logs:
    enabled: true
    min-level: INFO
    buffer-size: 10000
    mdc-trace-id-key: traceId
    mdc-span-id-key: spanId
  business:
    enabled: true
    max-tag-values: 50
    metrics: []            # list of rules, see §8.5
  buffer:
    http-capacity: 20000
    span-capacity: 10000
    log-capacity: 10000
  store:
    type: memory           # only 'memory' in v1; enum ready for REDIS, JDBC
  ui:
    enabled: true
    path: /optic
    access: LOCALHOST
    role: OPTIC
  redact:
    attribute-patterns: "(?i).*(password|secret|token|authorization|cookie).*"
```

- Validate in the records' compact constructors (`resolution` ≥ 1s, `retention` ≥ `resolution`, `path` starts with `/`, etc.), failing startup with a message naming the property (D-007).
- Generate configuration metadata (`spring-boot-configuration-processor`) so IDEs autocomplete.

### 12.2 Auto-configuration and conditions

| Auto-configuration | Conditions |
|---|---|
| `OpticCoreAutoConfiguration` | `@ConditionalOnBooleanProperty(name="optic.enabled", matchIfMissing=true)` |
| `OpticHttpAutoConfiguration` | core + `optic.http.enabled` + `@ConditionalOnWebApplication(type=SERVLET)` + `@ConditionalOnClass(ServerRequestObservationContext.class)`; after Boot's observation auto-config |
| `OpticTracingAutoConfiguration` | core + `optic.traces.enabled` + `@ConditionalOnClass(SpanExporter.class)`; no ordering against Boot's OpenTelemetry auto-config, which collects exporters lazily (D-016) |
| `OpticLoggingAutoConfiguration` | core + `optic.logs.enabled` + `@ConditionalOnClass(name="ch.qos.logback.classic.LoggerContext")` + Logback is the active `LoggingSystem` |
| `OpticBusinessAutoConfiguration` | core + `optic.business.enabled`; config-driven part also `@ConditionalOnClass(Advisor.class, AspectJExpressionPointcut.class)` |
| `OpticUiAutoConfiguration` | core + `optic.ui.enabled` + `access != DISABLED` + servlet web app + Thymeleaf on classpath; after Thymeleaf and Boot's servlet security auto-configs so the host's default security chain is kept (D-017) |

All Optic beans are `@ConditionalOnMissingBean` so users can replace any of them (e.g. a custom `MetricStore`).

When a feature is skipped because of a missing class or wrong web type, log one INFO line at startup naming the feature and the reason. Print a single startup banner line: `Optic ready at http://localhost:{port}{path} (metrics, traces, logs, business; store=memory)`.

### 12.3 `OpticEnvironmentPostProcessor` defaults

Adds a **lowest-precedence** property source, so user settings always win:

- `management.tracing.sampling.probability=1.0` (Boot's default is lower; Optic needs traces to show anything in dev). Document clearly; recommend lowering in production.
- `management.observations.annotations.enabled=true`.
- `management.otlp.{metrics,tracing,logging}.export.enabled=false`, only when no OTLP endpoint is configured, so apps without a collector don't log export failures (D-013).

---

## 13. Threading, performance and memory budget

- Request path cost: one `nanoTime()` at start, one record + one `offer()` at stop. Target < 2 µs p99 added latency (a JMH benchmark was optional and is not part of v1).
- Single flusher thread; all store writes on it. UI reads are concurrent and copy-on-read.
- Memory: typical apps (≤ 50 endpoints) stay around 15–25 MB; the hard worst case with every default cap full is about 65 MB. Document the formulas in `docs/CONFIGURATION.md`:
  - metrics: up to 500 series × 360 slots × ~250 B ≈ 45 MB when the series cap is full; a 30-endpoint app uses ≈ 3 MB
  - traces: 1,000 traces × ~20 spans × ~600 B ≈ 12 MB
  - logs: 10,000 × ~600 B ≈ 6 MB
- No `synchronized` on hot paths besides the aggregator inside the flusher thread.

---

## 14. Testing strategy

| Layer | Tests |
|---|---|
| `histogram` | percentile accuracy vs. known distributions; merge associativity; `+Inf` handling |
| `store.memory` | ring overwrite, same-bucket merge, series cap, trace eviction keeps errors/slowest, log traceId index after overwrite |
| `collect` | handler maps route/status/exception correctly (mock contexts); span mapper truncation and redaction; appender filters own loggers; buffer drops without blocking |
| `query` | cross-bucket and cross-instance aggregation (feed two fake instances), re-bucketing per range |
| auto-config | `ApplicationContextRunner`: each feature on/off via property, missing classes, WebFlux app, Log4j2, `@ConditionalOnMissingBean` override |
| UI | MockMvc: every route renders 200 with empty data and with fixture data; access modes (localhost filter, role, any, disabled) |
| architecture | ArchUnit rules from §3.1 |
| end-to-end | `optic-sample-app` `@SpringBootTest(webEnvironment=RANDOM_PORT)`: fire 200 requests incl. errors, wait for 2 flushes, assert overview numbers, a trace with logs, a config-driven business metric |

---

## 15. Milestones (build in this order)

| # | Milestone | Done when |
|---|---|---|
| M1 | Project skeleton: Gradle Kotlin DSL multi-project, `build-logic` conventions, version catalog, 5 modules, wrapper, Spotless, ArchUnit, CI workflow (`./gradlew build`) | `./gradlew build` green with empty modules |
| M2 | Model + histogram + store SPI + in-memory stores with tests | §14 store and histogram tests pass |
| M3 | Buffer, flusher, instance identity, core auto-config, properties + metadata | context starts in sample app, flusher logs nothing, self-metrics present |
| M4 | HTTP collector + predicate | sample app traffic produces `HttpBucket`s (assert via store in test) |
| M5 | Query layer (overview, endpoints) | query tests pass |
| M6 | UI shell: layout, Overview, Endpoints, assets, path prefix, access filter | open `/optic` in sample app and see live numbers |
| M7 | Traces: exporter, trace store, trace list + detail UI with waterfall | slow sample request visible with spans |
| M8 | Logs: appender, log store, logs UI, trace↔logs linking | clicking a trace shows its logs |
| M9 | Business metrics: config rules, annotations, `OpticMetrics`, sampler, Business UI | sample app's `orders.placed` and `payment.duration` show up |
| M10 | Instances + Config pages, security modes, redaction, startup banner | all §14 tests pass |
| M11 | Docs: README (quick start in 3 steps), `CONFIGURATION.md`, `DECISIONS.md`; sample app load generator (`/demo/load?rps=20&errorRate=0.05`) | a new user can follow README to a working dashboard in < 5 minutes |

---

## 16. Sample app (`optic-sample-app`)

- Endpoints: `POST /api/orders`, `GET /api/orders/{id}`, `GET /api/products`, `POST /api/payments` (random 50–900 ms delay, 5% `PaymentTimeoutException`), `GET /api/cart`.
- Config demonstrates one counter rule, one timer rule, one `@Counted` method and one `OpticMetrics.gauge`.
- `optic.ui.access=ANY` only in the sample's `application-demo.yml` profile.
- Built-in load generator endpoint (demo profile only) using virtual threads + `RestClient`.

---

## 17. v2 extension points (do not implement, do not break)

- `optic.store.type=redis|jdbc` → new modules `optic-store-redis`, `optic-store-jdbc` implementing the §6 SPI; selected by property + `@ConditionalOnClass`.
- `optic.mode=embedded|server` → `optic-server` app = `optic-ui` + query + store module, no collectors.
- Multi-instance UI: instance selector already passes `InstanceFilter`; `InstanceRegistry` already returns a list.
- Background jobs (retention purge for shared stores) will need a distributed lock (ShedLock or Spring Integration `LockRegistry`); keep store retention behind the store interface so this stays a store concern.
- OTLP ingest (v3): keep `model` field names aligned with OTLP concepts (resource → `InstanceId`, span fields, log record fields).

---

## 18. Glossary

- **RED**: Rate (throughput), Errors, Duration (latency).
- **Bucket**: a fixed time slot (default 10s) holding aggregated HTTP or business data.
- **Signal**: a raw item produced by a collector (HTTP measurement, span, log line) before it is flushed.
- **Business metric**: an application-defined meter tagged `optic.business=true`.
