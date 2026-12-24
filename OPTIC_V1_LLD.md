# Codefarm Optic — v1 Low-Level Design

> **Trace it. Fix it. Ship it.**
> An embedded observability starter for Spring Boot: add one dependency, open `/optic`, see throughput, latency, errors, logs, traces and business metrics for your app.

> **Status:** v1 is implemented and released as `0.1.0` on Maven Central. Where the build differs from the original
> plan, this document now describes what was built and points to the decision in `docs/DECISIONS.md` (D-nnn).
> For a shorter as-built tour, see `docs/ARCHITECTURE.md`. §19 (request path) and §20 (one
> Optic for many services, except its database storage) are built for 0.2.0.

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
├── .github/workflows/              ci.yml (./gradlew build), release.yml (v* tag → Maven Central), snapshot.yml (manual → snapshot repository)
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
├── store/spi/             MetricStore, TraceStore, ConnectionStore, LogStore, InstanceRegistry, queries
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
- The request root is kept at the span cap, and failed component spans don't fail a trace (§19.6).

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

- `SignalBuffer`: three bounded `ArrayBlockingQueue`s (http, span, log), capacities from properties (default 20,000 / 40,000 / 10,000). `offer()` only; on full, drop and increment a `LongAdder` dropped counter per signal type. Never blocks.
- **HTTP aggregation happens before the store:** `SignalFlusher` drains `HttpSignal`s into an `HttpAggregator` keyed by `(EndpointKey, bucketStart)` with a `LatencyHistogram.Recorder`, then emits `HttpBucket`s for buckets that are complete or at flush time. (Partial buckets are written and merged by the store on the next flush; stores must merge same-start buckets.)
- `SignalFlusher`: one daemon platform thread from a `ScheduledExecutorService`, period `optic.flush-interval` (default 2s). Each run: drain up to N per queue, aggregate, write batches to stores, sample business meters (§8.5), heartbeat the instance. Exceptions are caught per store, logged at WARN (rate-limited), and counted.
- On shutdown (`OpticFlusherLifecycle.stop()`, a `SmartLifecycle`): run a final flush, then shut down.
- Self-metrics (registered into the host `MeterRegistry`, tag `optic.internal=true`): `optic.buffer.dropped{signal}`, `optic.buffer.size{signal}`, `optic.flush.duration`, `optic.store.write.failures{store}`, `optic.store.series`, `optic.store.series.dropped`, `optic.store.connections`, `optic.store.connections.dropped`, `optic.store.traces`, `optic.store.spans.dropped`, `optic.store.logs`, `optic.business.eval.failures{metric}`.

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
| `/optic/services` | One row per service (§20.8) | every 5s |
| `/optic/service-map?name=&from=&to=&focus=&view=` | Which services call each other (§20.8a) | every 5s |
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
    max-connections: 500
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
    span-capacity: 40000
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
- 0.2.0 adds `optic.traces.components.*` and `optic.traces.response-header` (§19.9).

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
- Component spans (0.2.0) have their own time and memory budget (§19.10).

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

M1–M11 are v1. 0.2.0 continues with M12–M19 in §19.13; one Optic for many services is M20–M24 in §20.11.

---

## 16. Sample app (`optic-sample-app`)

- Endpoints: `POST /api/orders`, `GET /api/orders/{id}`, `GET /api/products`, `POST /api/payments` (random 50–900 ms delay, 5% `PaymentTimeoutException`), `GET /api/cart`.
- Config demonstrates one counter rule, one timer rule, one `@Counted` method and one `OpticMetrics.gauge`.
- `optic.ui.access=ANY` only in the sample's `application-demo.yml` profile.
- Built-in load generator endpoint (demo profile only) using virtual threads + `RestClient`.

---

## 17. v2 extension points (do not implement, do not break)

Sending data to another Optic and database storage are now designed in §20, which wins where the two differ.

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

---

## 19. Request path — component spans (0.2.0)

> **Status:** M12 (§19.6) and M13 (§19.3, §19.4, component properties of §19.9) are built, M14 was tried on the sample app (D-021), M15 (§19.5) is built (D-022), M16–M18 (§19.7, §19.8) are built (D-023), and M19 is done (D-024). A throwaway spike against Spring Boot 4.2.0 on JDK 25 confirmed the approach; its
> results are in §19.11. Where this section changes a v1 rule, the v1 section links here.

### 19.1 Goal and scope

Open a trace and see every Spring component the request crossed, in call order, with timings and the step that failed:

```
http post /api/orders
└─ OrderController.place
   └─ OrderService.place
      └─ ProductCatalog.find
```

v1 already has the rest: W3C trace ids, the waterfall and trace↔logs linking. Today only HTTP spans and `@Observed` methods appear in a trace; this section adds a span per call into an application bean.

- **On by default**, switched off with `optic.traces.components.enabled=false`.
- **Trace id format is unchanged:** W3C `traceparent`, 32 hex characters, as Boot produces it. B3 is accepted inbound. Optic never defines its own format.
- **The promise is "every Spring component the request crossed", not "every method".** Calls that don't go through a Spring proxy are invisible: private methods, `this.method()`, static methods, objects created with `new`. Seeing them needs a Java agent, which Optic does not use.
- **Accuracy:** order, nesting and failures are exact for traced components on the request thread. Capture adds roughly 1 µs per call (D-024), so timings are reliable from about 1 ms and overstate very fast methods.
- **Non-goals for 0.2.0:** one view across several services (§19.8), SQL statements (the likely next feature), method arguments or return values, `@Bean`-declared classes without a stereotype, WebFlux, sampling profilers.

### 19.2 Capture approach

One Spring AOP `Advisor` with an interceptor that opens a child span through Micrometer's `Tracer`. The span then follows the normal route: batch span processor → `OpticSpanExporter` → `SignalBuffer` → `TraceStore`.

| Alternative | Why not |
|---|---|
| An `Observation` per call | Creates a timer per method: extra meters and series in the host's registry |
| A private path list outside OpenTelemetry | Loses nesting with HTTP and `@Observed` spans, and other tools can't see it |
| Java agent (ByteBuddy) | Breaks the "no agent" promise |

New and changed types:

| Module | Type | Role |
|---|---|---|
| `optic-core` `collect.component` | `ComponentEligibility` (`ClassFilter`) | decides which bean classes are traced (§19.3), remembers skipped ones with a reason |
| | `ComponentPointcut` | combines it with the method rules (§19.3) |
| | `ComponentSpanInterceptor` (`MethodInterceptor`) | opens the span (§19.4) |
| | `ComponentBudget` | per-trace span limit, carried in the OpenTelemetry `Context` |
| `optic-core` `query` | `RequestPath`, `PathStep`, `FlowDiagram`, `SkippedComponent` | view records (§19.7) |
| `optic-spring-boot` | `OpticComponentAutoConfiguration` | advisor and context propagation |
| `optic-spring-boot` `http` | `OpticTraceIdHeaderFilter` | optional response header (§19.8) |

`optic-core` gains `io.micrometer:micrometer-tracing` as an optional dependency (`compileOnly` + `testImplementation`); the starter already brings it at runtime.

### 19.3 Which beans are traced

A bean is a candidate when its class is inside the configured packages **and** either:
- it carries `@Component` directly or as a meta-annotation (`@Controller`, `@RestController`, `@Service`, `@Repository`), or
- it is a JDK proxy implementing an application interface (Spring Data repositories, declarative HTTP clients).

Packages default to Boot's `AutoConfigurationPackages`.

Proxying a bean that was not proxied before can break the host app, so a candidate is **skipped** when any rule below matches. The rules are checked against the user class and its superclasses, except for JDK proxies, which are already proxied.

| Skip when the class | Without the rule |
|---|---|
| is `final` or a `record` | startup fails |
| is `sealed` | startup fails |
| is `private`, or has only private constructors | startup fails |
| has any interface, while `spring.aop.proxy-target-class=false` or `spring.aop.auto=false` | startup fails if the bean is injected by its class |
| has or inherits a non-private `final` instance method | the method runs on the proxy, whose fields are null: `NullPointerException` |
| has a private method Spring calls itself (`@GetMapping`, `@EventListener`, `@Scheduled`, … — any annotation marked `@Reflective`) | startup fails, or the method runs on the proxy: `NullPointerException` |
| inherits a package-private method from another package | the method runs on the proxy, like a `final` one |
| has a `public` or package-private instance field | readers of the field see null |
| is a servlet `Filter` or `Servlet` | `NullPointerException` during filter init |
| is a `BeanPostProcessor`, `BeanFactoryPostProcessor`, `Advisor`, `Advice`, `AopInfrastructureBean` or `@Aspect` | infrastructure, created too early to proxy |
| is `@Configuration` or `@ConfigurationProperties` | harmless, but only noise in a path |

Skipping is never silent: each skipped class appears on the Config page with its reason (§19.7), and the startup INFO lines state only the count.

Methods: `equals`, `hashCode`, `toString`, bridge methods and anything declared on `Object` are not traced. A method covered by `@Observed` (on the method or class) is not traced either while `management.observations.annotations.enabled=true`, because it already has a span.

### 19.4 The interceptor

```java
public @Nullable Object invoke(MethodInvocation call) throws Throwable {
    ComponentBudget budget = ComponentBudget.current();          // from the OpenTelemetry Context
    if (budget == null) {
        if (!Span.current().getSpanContext().isSampled()) {      // io.opentelemetry.api.trace.Span
            return call.proceed();                               // no trace, or not sampled
        }
        // outermost component: open a budget for this trace, then record
    }
    if (!budget.tryAcquire()) {
        return call.proceed();                                   // over the limit: counted, not recorded
    }
    // start span, put it in scope, proceed, record the failure, end span
}
```

- **Name:** `OrderService.place` (simple class name + method). For JDK proxies use the application interface, so a repository reads `ItemRepository.findById`, not `SimpleJdbcRepository.findById`. Names are computed once per method and cached.
- **Attributes:** `code.function.name` (OpenTelemetry semantic convention, fully qualified) and `optic.component` = `controller|service|repository|component`. `optic.component` is how the store and query layer recognise a component span.
- **Never recorded:** arguments, return values, field values. Exception type and message are recorded, as for every v1 span.
- **Budget on entry:** the limit is spent when a call starts, so callers are always recorded before their callees and the tree stays connected. The outermost component span ends last and carries `optic.components.dropped=<n>` when calls were left out.
- **Never break the call:** a failure inside Optic's own code before or after `proceed()` is caught and counted. `proceed()` runs exactly once, and its exception is rethrown unchanged.
- **`Tracer` is resolved lazily** through `ObjectProvider`, on the first sampled call, so the advisor never initialises tracing early.
- **Budget before span:** open the budget's scope before creating the span. Micrometer spans restore the context they were created in, so a budget added afterwards is lost.
- **Advisor order:** `Ordered.HIGHEST_PRECEDENCE + 100`, outside `@Transactional`, so a service span includes commit time.
- The span measures the method call. For methods returning a future, that is the time to return it, not to complete it.

`OpticComponentAutoConfiguration` declares the advisor as a `static` `@Bean` with `ROLE_INFRASTRUCTURE` and reads its settings through `Binder`, like `OpticBusinessAutoConfiguration`. Conditions: core + `optic.traces.enabled` + `optic.traces.components.enabled` + `Advisor` and Micrometer `Tracer` on the classpath.

### 19.5 Threads

| Work runs on | Result |
|---|---|
| the request thread | complete |
| `@Async` / Boot's task executor | captured only with `spring.task.execution.propagate-context=true` (Boot's default is `false`) |
| the app's own executors, `new Thread` | missing, unless the app propagates context itself |
| `parallelStream()` | partial: only the share that runs on the calling thread |

- Optic does **not** turn on `propagate-context`: it changes how the host's tasks run, so it is the user's choice. Document it in `docs/CONFIGURATION.md`.
- With propagation on, async spans attach to the HTTP span instead of the calling component, because only the current `Observation` travels. Register Micrometer's `ObservationAwareSpanThreadLocalAccessor` in the `ContextRegistry` when no accessor with its key exists, and remove it when the context closes: the registry is shared by the whole JVM.
- The budget travels with the calling component's span, so propagated work counts towards the same `max-per-trace` (D-022). Calls dropped after the outermost component has returned are in the `optic.components.dropped` metric, but not in its span attribute.

### 19.6 Trace store changes

1. **Keep the root.** Children end before their parents, so the HTTP span arrives last. In v1 a trace at `max-spans-per-trace` rejected it and lost its name and route. `TraceEntry` now lets a request root (`SERVER` or parentless) replace a stored leaf span at the cap, successful ones first. The cap stays a hard limit, so a trace id reused by many requests can't grow a trace without bound (D-019). The component budget (100) stays below the cap (200), which leaves room for other spans.
2. **Handled exceptions are not failed requests.** In v1 any failed span made the whole trace an error. With component spans, an exception that the caller handles, or that becomes a 404, would mark the trace failed and fill the `keep-errors` reservoir. Failed spans that carry `optic.component` therefore **don't** affect the trace status; the root and all other spans count as before.
3. **Bigger span buffer.** The default of `optic.buffer.span-capacity` is 40,000 instead of 10,000. With a 2s flush, 10,000 tops out near 5,000 spans/s; 40,000 allows about 20,000 spans/s.

The store SPI does not change.

### 19.7 Request path page

The trace page shows one request in three views. The clickable reference is `docs/ui/request-path-mockup.html` (sample data); follow it for layout, wording and colours.

| View | Question it answers | Link |
|---|---|---|
| **Flow** | Where did the request go? | `?view=flow` |
| **Steps** | What called what, and how long did each take? | `?view=steps` |
| **Waterfall** (v1) | When did each step run? | `?view=waterfall` |

The views are plain links that work without JavaScript. Without `view`, wide screens show Flow and screens up to 800px show Steps, because the diagram gets long and small there. The server renders both in that case and a media query shows one, so nothing depends on JavaScript or the user agent. Selecting a step in any view uses the existing span panel.

#### Shared by all views

`TraceQuery.detail` also returns a `RequestPath`: the same spans as a tree of `PathStep`s, siblings ordered by start time.

- **Steps:** every span of the trace. `@Observed` spans and HTTP client calls are ordinary steps.
- **Service:** every `PathStep` carries the application name from its span's `InstanceId`. Steps shows it only when a trace holds more than one application, which cannot happen before a shared store exists.
- **Own time:** the step's duration minus the time covered by its children. Overlapping children count once; never below zero.
- **Repeats collapse:** siblings with the same name become one step with a count and total time (`ItemRepository.findById ×50`), and their children are grouped the same way. This is what makes N+1 calls visible. The panel shows calls, average and slowest. Failed steps are never collapsed.
- **Failure origin:** a failed step without a failed child is marked "Failed here"; failed steps above it are "Passed on". A failed step whose parent succeeded is "Handled by caller".
- **Summary sentence:** one line above the view. The first rule that applies wins: the request failed (which step, which exception); a failure was handled; one step repeated and took the most time; otherwise the step with the most own time.
- **Incomplete paths say so:** if `optic.components.dropped` is present, show "n more calls were not recorded" and that their time counts towards the caller's own time.

#### Network calls

A step whose span kind is `CLIENT` is a network call and looks different from internal steps in every view.

- **Target:** the host from `client.name` (set by Spring's HTTP clients), else `server.address`, else the span name.
- **Look:** a new colour token `--network: #8a2fb5`, always with a second cue: a "Network call" label in Steps, a striped bar in Waterfall, a dashed line in Flow. A failed call uses the warning colour and keeps the second cue.
- **Time split:** a bar under the summary shows "Inside `<app>`" and "Waiting for other services". Waiting is the time covered by `CLIENT` spans, with parallel calls counted once; inside is the rest. It includes the other service's own work, so don't label it as network time.
- **Limits to document:** database calls have no span, so their time counts as inside the app until SQL capture exists. HTTP clients not built from Boot's `RestClient.Builder` are not seen at all.

#### Steps

A nested list with connector lines: name, component type as plain text, share of the request as a bar, own time, total. On phones the bar and total are left out; the panel has them. Branches don't expand or collapse: repeats are already grouped.

#### Flow

A left-to-right diagram of the same steps that always fits the width of the page. The clickable reference for services is `docs/ui/service-flow-mockup.html`.

- **Boxes:** one per service, named after the application, with its component steps inside. The `SERVER` span is the box itself, not a step in it. A `CLIENT` span is the dashed line leaving the box, labelled with its name and duration.
- **Other services:** a box to the right. Without spans from that service it has a dashed border, the host name, and "No details inside" or "Call failed". With a shared store it shows that service's own components.
- **Open and closed services:** a closed service shows its name, endpoint, time inside and number of classes, with a `+`. If the whole diagram fits, all services are open; otherwise only the one that failed or took the most time. Services stay as the user leaves them; "Expand all" and "Collapse all" change all of them. A single service is always open and has no such controls.
- **Fitting the page:** steps get narrower first, then services that don't fit continue in a further band below. The browser reports its width and gets the diagram for it (`/fragments/flow`); without JavaScript it is drawn for 1080px. Very small screens scale it down. It never scrolls sideways.
- **Details:** services, the lines between them and steps can all be selected with the same `span` parameter. The `SERVER` span shows the service: caller, endpoint, instance, time inside and waiting, calls, slowest classes, and links to its logs, overview and traces. The `CLIENT` span shows the call: both services and how much time was spent on the way. Without a selected span, a request through several services starts with the service the summary is about.
- **Open services in the URL:** `open=` holds the `SERVER` span ids, `all` or `none`, so a reload or a shared link shows the same picture.
- **Start and End** both sit left of the first box, because the response returns the way the request came in. End shows the status code and total time.
- **Order** reads top to bottom among the calls of one component.
- **Layout** is computed in the query layer, like the waterfall: `FlowDiagram` holds positioned boxes, steps and lines, and the template writes HTML plus one SVG. The finished diagram is complete without JavaScript.
- **Large services:** above 30 steps in one service after grouping, draw only the branches that hold the slowest step and any failed step or call to a known service. Each omitted group becomes one "+n more" box, and a "Show all" link (`?view=flow&all=true`) draws everything.

**Animation** (`optic.js`, no library): a dot follows the calls in order while a caption describes each one. Steps not reached yet are dimmed. On a failure the dot turns to the warning colour and travels back until a caller handles the error, or to End.

- Plays once when the view opens, with Pause and Replay. Selecting a step does not interrupt it.
- It shows order, not real speed: internal calls take about 0.5s and network calls about 1s.
- With `prefers-reduced-motion: reduce` nothing plays on its own and the finished diagram is shown.
- The caption is not a live region, which would flood screen readers. Steps is the text equivalent of the diagram.

#### Skipped components

The Config page gains a `components` feature row (`38 traced, 3 skipped`) and a table of skipped classes with reasons, through `ConfigReport`.

### 19.8 Finding a trace by id

- **Search box** on the Traces page: `GET /optic/traces?traceId=…` trims and lowercases the value, then redirects to `/optic/traces/{traceId}`. Anything other than 32 hex characters shows "Not a trace id" next to the field.
- **Response header**, off by default: `optic.traces.response-header=X-Trace-Id` adds the trace id to every response, so a caller can report it. The filter runs inside Spring's server observation filter and sets the header before the chain, since the response may be committed afterwards.
- **`trace-missing.html`** must name both causes: the trace was evicted, or the request was never sampled. With sampling below 100%, most ids found in logs have no stored trace.

**Requests from other services.** The trace id already crosses services, because Boot reads and writes `traceparent`:

| Case | Behaviour |
|---|---|
| A request arrives with a `traceparent` | Optic keeps that trace id; the HTTP span keeps the caller's span id as its parent (confirmed for the id in the spike) |
| This app calls another service | The id is sent when the client is built from Boot's injected `RestClient.Builder`; a plain `RestClient.create()` sends nothing |
| One path across A → B → C | Not in 0.2.0: each app stores only its own spans. It needs one Optic for all services (§20); the records already hold what it takes |
| The caller did not sample the request | Nothing is stored here either: Boot's default sampler follows the caller's decision |

- Never reject or replace an incoming id, and never treat a remote parent as a missing span: the HTTP span is simply the local root.
- Clocks differ between hosts, so a cross-service view must nest steps by parent id, never by timestamp.
- Document for public endpoints: outside callers can choose trace ids and force sampling, so strip `traceparent` at the gateway.

### 19.9 Configuration

```yaml
optic:
  traces:
    components:
      enabled: true
      packages: []           # default: the application's auto-configuration packages
      max-per-trace: 100     # 1 or more; capped below max-spans-per-trace (D-020)
    response-header:         # unset = no header, e.g. X-Trace-Id
  buffer:
    span-capacity: 40000     # was 10000
```

New self-metrics, tagged `optic.internal=true`: `optic.components.dropped`, the calls left out by the per-trace limit, and `optic.components.failures`, the calls Optic could not record because of an error.

**Other backends:** component spans are ordinary spans, so a configured OTLP exporter sends them too, which can raise a vendor bill. There is no "Optic only" switch: hiding them from OTLP would leave its traces with missing parents. Document it next to the on/off property.

### 19.10 Performance and memory

Component spans cannot meet the 2 µs per-request target in §13. That target still holds for the HTTP recorder; this feature has its own:

| Case | Budget |
|---|---|
| Sampled call, tight loop | ≤ 2 µs mean |
| Unsampled or untraced call | ≤ 0.5 µs mean |
| Request with 20 component calls | ≤ 100 µs added at p50 |

All three are met: 0.32 µs, 0.04 µs and 20 µs (D-024).

Memory at ~600 B per span (an upper estimate; component spans measured 310–350 B), with default caps (1,250 retained traces):

| Traces | Memory |
|---|---|
| ~25 spans each | ≈ 19 MB |
| every trace at the component limit (~100 spans) | ≈ 76 MB |
| every trace at `max-spans-per-trace` (200) | ≈ 150 MB |
| span buffer completely full (40,000) | ≈ 24 MB, transient |

The "about 65 MB" worst case in §13 assumes ~20 spans per trace. Update the formulas in `docs/CONFIGURATION.md` with this feature, and recommend lower sampling or `max-traces` for small heaps.

### 19.11 Evidence from the spike

| Question | Result |
|---|---|
| Is proxying safe? | 18 bean shapes: without rules, 6 failed at startup and 4 at runtime. With the rules in §19.3, all 18 worked. |
| Is the tree right? | Yes for nested calls, failures and a Spring Data repository. |
| What happens to a 300-call request? | v1 kept 200 leaf spans and lost the root and route. With a budget of 100: 101 connected spans. |
| Cost per call | ≈ 0.7 µs sampled, ≈ 0.2 µs unsampled (tight loop) |
| Cost per request, 20 component calls | p50 34–76 µs, p99 130–315 µs |
| 500 req/s × 21 spans | 10,000-span buffer dropped 52%; 40,000 dropped none |

Timings come from a busy laptop (Apple M4 Pro, load average ≈ 10), so treat them as orders of magnitude.

**Specified here but not tried in the spike:** the trace status rule (§19.6), the `@Observed` exclusion, the response header, declarative HTTP clients, and reading the sampled flag from OpenTelemetry's current span. **Not tested at all:** Kotlin, devtools, native image, startup time, a large real application (the last two are covered by M14).

### 19.12 Testing

| Layer | Tests |
|---|---|
| `collect.component` | every row of the §19.3 table, one test per bean shape; budget spent callers-first; `proceed()` called once when Optic's code fails; exception rethrown unchanged; no arguments in attributes |
| `store.memory` | root accepted at the cap; a failed component span leaves the trace status alone |
| `query` | service name per step, with spans from two applications in one trace; own time with overlapping children; grouping of repeats; failure origin, passed on, handled; each summary rule; time split with parallel network calls; flow layout has no overlapping boxes, and over 30 steps keeps the slowest and failed branches |
| auto-config | on/off, missing `Tracer`, missing AOP, custom packages, `proxy-target-class=false`, circular references, accessor removed on close |
| UI | all three views with normal, failed, handled, repeated and truncated traces, and with a network call; no `view` renders Flow and Steps; trace id search with valid, unknown and malformed ids |
| end-to-end | sample app: `POST /api/orders` yields controller → service → catalog in order, and `OrderService.place` appears once |

### 19.13 Milestones

| # | Milestone | Done when |
|---|---|---|
| M12 | Trace store and buffer changes (§19.6) | a trace over the cap keeps its root and route |
| M13 | Capture: eligibility, interceptor, budget, properties, auto-config | the sample app's order request shows the path in the existing waterfall |
| M14 | **Trial on a real application, before any UI work** | coverage, startup time and overhead recorded in `docs/DECISIONS.md`, and the go-ahead below given |
| M15 | Async propagation (§19.5) | an `@Async` call nests under its caller when `propagate-context=true` |
| M16 | Steps view, network calls and time split, skipped components on the Config page | a failed network call is identifiable in Steps and Waterfall without relying on colour |
| M17 | Flow view with animation | matches the mockup for every sample request; complete without JavaScript and with reduced motion |
| M18 | Trace id search, response header, clearer missing-trace page | an id copied from a response header opens its trace |
| M19 | Docs and a benchmark rerun on an idle machine | results recorded in `docs/DECISIONS.md`; budgets in §19.10 met or revised |

**M14 decides whether the rest is built as designed.** For a handful of typical requests, compare the captured path with the code and record: components missing and why (skipped, no stereotype, self-invocation), startup time with the feature on and off, and added latency. If important components are missing, change the rules in §19.3 first, for example by including `@Bean`-declared classes.

The benchmark is a manual run; don't add JMH to the build.

### 19.14 To verify while building

1. ~~The cost of a failing call through several components.~~ Checked in M13: about 7–12 µs per layer, so every layer records the full exception.
2. ~~Whether Boot 4.2 registers a span `ThreadLocalAccessor` in some setups, so Optic never adds a second one.~~ Checked in M15: Boot 4.2.0 registers none; Optic still backs off when one exists (D-022).
3. ~~The order of Boot's server observation filter, for the response header filter.~~ Checked in M18: `HIGHEST_PRECEDENCE + 1`; Optic's filter uses `HIGHEST_PRECEDENCE + 2`.
4. ~~That Boot's default sampler follows the caller's decision, with a `traceparent` ending in `-00`.~~ Checked in M18: nothing is stored, and the caller's id is still returned.
5. That `client.name` reaches the stored span for `RestClient`, `WebClient` and declarative HTTP clients. Checked in M16 for `RestClient`, successful and refused; the other two are open.
6. That startup time stays acceptable with several hundred newly proxied beans (M14).

---

## 20. One Optic for many services

> **Status:** M20–M23 are built (deviations: D-025 to D-028 in `docs/DECISIONS.md`); database storage (M24) follows later.
> Where this section changes an earlier rule, it says so.

### 20.1 Goal and scope

Today every service has its own dashboard, and a request that crosses three services is split into three partial traces. With this feature one service runs Optic and the others send their data to it:

```
order-service      (no optic.url)   dashboard + stores  ◄──┐
payment-service    optic.url=http://localhost:8080/optic ──┤  POST /optic/api/ingest
inventory-service  optic.url=http://localhost:8080/optic ──┘
```

| | `optic.url` not set (default) | `optic.url` set |
|---|---|---|
| Role | **Receiver**: works alone, or takes data from others | **Sender** |
| Collects HTTP, traces, components, logs, business metrics | yes | yes |
| Dashboard, query layer, stores | yes | none |
| Data goes to | its own stores | the receiver, on each flush |

`optic.enabled=false` still switches everything off, in both roles.

**In scope:** sending and receiving, a service dimension on every page, one trace across services, a services page.
**Later:** database storage (§20.9), a standalone `optic-server`, more than one receiver.
**Out of scope:** receiving OTLP, alerting, discovering the receiver automatically.

**What it is sized for:** a developer machine or a small group of services. It is not meant for thousands: 100,000 services sending every 2 seconds are 50,000 requests per second into one business application, and if that application restarts, everyone loses the dashboard. Growing means replacing the receiver, not the senders, so `optic.url` and the protocol in §20.4 are the parts to keep stable.

### 20.2 Service dimension (do this first)

The data already carries an `InstanceId`, but the pages were built for one application. Without these changes a shared store shows wrong numbers.

| Problem today | Change |
|---|---|
| `OverviewQuery` groups by method and route, so `GET /api/orders` of two services becomes one row | Group by service and endpoint |
| `BusinessMetricQuery` groups by metric name only | Group by service and name |
| Filters accept one instance or all | `InstanceFilter` and `InstanceScope` also take an application name; URL parameter `service` |
| `HttpBucket.merge` requires equal `InstanceId`s including `startedAt`. A service that restarts within one bucket makes the whole write fail | Compare `InstanceId.key()`; keep the newer `InstanceId`. Same for `BusinessSample` |
| `max-spans-per-trace` is shared by all services in a trace | Apply the limit per service within a trace |
| `InMemoryInstanceRegistry` never forgets an instance | Remove instances silent for longer than the metric retention |

- **Pages:** a service selector before the instance selector. Endpoints, logs, traces and business metrics show the service name when more than one service is known; with one service the pages look as they do now.
- **Service name** is `spring.application.name`. Two services without one would both be called `application`, so a sender without a name logs one WARN at startup.

### 20.3 Sending

`SignalFlusher` stops writing to stores directly and hands one `FlushBatch` (HTTP buckets, business samples, spans, logs, heartbeat) to a `SignalSink`:

| Sink | Used by | Does |
|---|---|---|
| `StoreSink` | receiver | writes to the four stores, as the flusher does today |
| `RemoteSink` | sender | sends the batch to the receiver |

`BusinessMeterSampler` returns its samples instead of writing to `MetricStore`.

**The host application never notices the receiver.** Sending happens on `optic-flusher` only.

- **One batch at a time.** Until it is accepted, the flusher does not drain the buffers. They are already bounded: when full, new signals are dropped and counted (`optic.buffer.dropped`), so there is no second queue and no unbounded memory.
- **HTTP signals are the exception:** they are still aggregated while waiting, because buckets are small. At most 5 minutes are kept.
- **Business counters** are not sampled while waiting; their increase is counted at the next successful flush.
- **Timeouts:** connect 2s, request 5s. **Retry:** after 2s, doubling to 30s.
- **Large flushes** are split into requests of at most 5,000 records.
- **Shutdown:** one last attempt, at most 2s.
- **Logging:** one INFO when connected, one WARN when the connection is lost, one INFO when it is back. No fallback to a local dashboard, which would scatter the data again.
- **Client:** the JDK's `HttpClient`. It adds no dependency and is not instrumented, so sending never creates spans or metrics of its own.

| Response | Meaning | Sender does |
|---|---|---|
| 202 | accepted | next batch |
| 429, 503, timeout, no connection | busy or down | retry the same batch |
| 400, 413 | batch refused | drop and count it, WARN |
| 401, 403 | token missing or wrong | WARN naming `optic.token`; retry every 60s |
| 404 | not an Optic receiver | WARN naming `optic.url`; retry every 60s |
| 426 | protocol version not supported | WARN to upgrade the receiver; retry every 60s |

Self-metrics on the sender: `optic.remote.sent`, `optic.remote.failures`, `optic.remote.dropped`.

### 20.4 Protocol

`POST {optic.url}/api/ingest`, JSON, gzip.

| Header | Purpose |
|---|---|
| `X-Optic-Protocol: 1` | protocol version. Fields may be added within a version and unknown ones are ignored |
| `Authorization: Bearer …` | the token, when set |
| `Content-Type: application/json` | required; see §20.6 |

The body holds the sender's `InstanceId` and version once, a sequence number, and the lists of records. Wire types are separate records from `model`, so the model can change without breaking old senders. Histograms are sent as pairs of bucket index and count, since most of the buckets are empty.

**A batch is never counted twice.** A sender may repeat a batch when only the response was lost. Sequence numbers rise by one per instance start, and the receiver ignores a number it has already accepted from that instance and still answers 202.

**Upgrades:** update the receiver first. It accepts its own protocol version and the one before.

### 20.5 Receiving

- The ingest controller lives in `optic-spring-boot`, not `optic-ui`, so the UI keeps talking only to the query layer.
- **Single writer stays.** Stores expect one writing thread, so the controller only validates the batch and puts it in a bounded queue; the flusher thread writes it. A full queue answers 503 with `Retry-After`. Queue limit: 64 batches and 32 MB of decompressed data.
- **Validation:** decompressed size at most 8 MB, enforced while reading; at most 5,000 records; ids are hexadecimal; the length limits of §8 are applied again. Never trust a sender's values.
- **Time:** records older than the retention or more than 5 minutes in the future are dropped and counted. A bucket far in the future would otherwise block its slot in `BucketRing`.
- **Bucket size:** if a sender uses a smaller `optic.metrics.resolution`, its buckets are merged into the receiver's. A larger one is kept as it is and noted on the Instances page.
- The path is excluded from observations, like the rest of `/optic`.
- `optic.ui.access=DISABLED` hides the pages but does not stop receiving; `optic.ingest.enabled=false` does.

**Shared limits:** `max-series`, `max-traces` and the log buffer hold the data of all services. A noisy service can push out the others' logs, so each service is guaranteed an equal share of the log buffer: when it is full, the service with the most lines loses its oldest one. Document raising the limits on a receiver.

### 20.6 Security

| Request comes from | Without `optic.token` | With `optic.token` |
|---|---|---|
| the same machine | accepted | token required |
| another machine or container | refused (403) | token required |

- "The same machine" means a loopback client address **and** a loopback `Host` **and** no `Forwarded` or `X-Forwarded-*` header. Behind a local reverse proxy every request looks local otherwise.
- Requiring JSON makes browsers ask first (CORS preflight), so a website cannot post to a developer's Optic.
- The token is compared in constant time and never logged or shown on the Config page. Over a network, use HTTPS.
- With Spring Security, the ingest path gets its own filter chain: no session, no CSRF token, checked by the rules above. The chain for the pages (§11) does not change.
- Redaction (§11) happens in the sender, before anything leaves the service.
- Containers do not share a loopback address, so Docker Compose setups need a token. The WARN for a 403 says so.

### 20.7 One trace across services

`traceparent` already carries the trace id, so spans of all services meet in the receiver's `TraceStore`. `FlowLayout` and Steps already draw several applications (§19.7).

- **Root:** prefer a span without a parent over the earliest start, because clocks differ. While that span has not arrived, use the current rule.
- **Duration** is measured on the root's service only, for the same reason.
- **Clock differences:** if a called service's `SERVER` span lies outside its `CLIENT` parent, shift that service's spans so it is centred inside the parent. Stored data is not changed.
- **Late spans:** services flush at different times, so a trace fills in over a few seconds. The trace page says "still arriving" when the trace is younger than 10 seconds and a parent is missing.
- **Waiting for other services** stays the time of `CLIENT` spans, even when the other service's steps are visible.
- **Limits to document:** the caller must use a client built from Boot's `RestClient.Builder`, and sampling follows the first service.

### 20.8 Pages and configuration

- **Services page** (`/optic/services`): one row per service with requests per minute, error rate, p95, instances and last contact. It is in the navigation, below Overview, when more than one service is known.
- **Instances page:** which instances are connected, their Optic version, and when they last sent data.
- **Config page:** shows the receiver's own configuration only, and says so.
- **Sender startup line:** `Optic sends data to http://localhost:8080/optic (no local dashboard)`.

| Property | Default | Meaning |
|---|---|---|
| `optic.url` | – | Address of the Optic that receives this service's data; this service then runs no dashboard |
| `optic.token` | – | Shared secret between senders and receiver; same value on both sides |
| `optic.ingest.enabled` | `true` | Whether this Optic accepts data from other services |

An `optic.url` that is not an absolute HTTP or HTTPS address fails startup, naming the property. If it points to the service itself, the sender gets 404, because senders have no ingest endpoint.

Settings about storage or pages (`optic.metrics.retention`, `optic.traces.max-traces`, `optic.ui.*`) have no effect on a sender.

### 20.8a Service map

`/optic/service-map` shows which services call each other, from recorded requests only. Reference for layout and wording: `docs/ui/service-map-mockup.html`. It is in the navigation below Services, under the same condition.

**Counting.** Stored traces can't be the source: they are evicted within minutes under load, and failed ones are kept longer, which would distort error rates. A `ConnectionStore` (SPI) gets the same spans as the `TraceStore` and keeps time buckets per connection (caller, called): calls, errors, duration histogram, last call, and the ids of the latest, latest failed and slowest trace.

- A connection is a `CLIENT` span and the `SERVER` span of another application whose parent it is. They arrive in either order and in different batches, so unmatched ones wait up to 30s. The number waiting is bounded; the oldest is settled early when it is full.
- A `CLIENT` span nobody answered counts for the service this caller reached at that host before, if there was exactly one. So calls to a service that is down still show as failures of that connection. Otherwise it counts for the host itself, drawn as a service that doesn't report here.
- Calls of a service to itself are left out.
- `optic.metrics.max-connections` (default 500) bounds the connections; further ones are dropped and counted (`optic.store.connections.dropped`). Connections without calls within the retention make room.

**Page.**

- **Map:** callers left of what they call, thicker lines for more calls, warning colour from 5% errors, dashed boxes for services that don't report here. Computed in the query layer for the width the browser reports, like Flow; never scrolls sideways. The order depends on names only, so the picture doesn't jump when it refreshes.
- **List:** the same connections as a table; the default up to 800px, and the text equivalent of the map.
- **Selecting** a service or a connection highlights it, fades the rest and shows details below the map. "Show only its direct connections" draws the map for one service and its neighbours.
- **Services without calls** to or from another one are listed below the map, with the note that they may still be connected.
- **Limit to document:** with sampling, only recorded requests count.

**Navigation.** Overview, Services, Service map, then the rest. An icon in the corner of the navigation reduces it to icons; the browser remembers the choice.

### 20.9 Later: database storage

**Until this is built, the receiver keeps data in memory: restarting it loses the history of every service.** Plain files were considered as a first step and rejected, because a database would replace them.

The plan is a module `optic-store-jdbc` that implements the store SPI (§6), with H2 in a local file as the default and Postgres as the next database.

A throwaway test with H2 2.5.252 on an Apple M4 Pro:

| Check | Result |
|---|---|
| Write 10,500 spans in 500 traces | ≈ 60 ms, worst 155 ms |
| Load one trace; latest or slowest 50 | < 1 ms (210,000 spans or fewer, warm) |
| Restart after a simulated crash | all 168,000 spans kept |
| A second process opens the file | refused: the file is locked |
| File size for 168,000 spans | 254 MB while running, 25 MB compacted |
| Jar size | 2.7 MB |

Decisions already made:

- **Location:** `optic.data.path`, default `<java.io.tmpdir>/optic/<application name>`, readable by the owner only. The full path is logged at startup. Temporary folders are cleaned by the operating system, so document setting a path for data worth keeping.
- **Only a receiver opens the database.** Senders never touch files.
- **`optic.store.type=memory`** keeps today's behaviour.
- **If the file can't be opened** (read-only container, already in use), use memory and log a WARN. Never stop the application.
- **If H2 can't read an older file,** set it aside, start a new one and log it. The host's Spring Boot version decides the H2 version.
- **Disk use is limited:** a maximum size property, retention deletes and compaction.
- **No `DataSource` bean,** so the host's own database setup is unaffected. One side effect remains: an application with JDBC but no database URL fails at startup today, and with H2 on the classpath starts on an empty in-memory database instead. Document it.
- **One set of store tests** runs against memory and H2, and later Postgres, so all stores behave alike.

### 20.10 Testing

| Layer | Tests |
|---|---|
| `query` | the same route in two services gives two rows; service filter on every query; restart within one bucket; trace with clocks 5s apart in both directions |
| `store.memory` | span limit per service; fair share of the log buffer; silent instances removed |
| sender | receiver down at startup, going away and coming back; every row of the response table; buffers stay bounded; shutdown within 2s; no spans or metrics about sending |
| service map | both ends of a call in either order; a call nobody answers; limits; no box overlaps another and no line crosses a box, for random maps and widths |
| receiver | repeated batch counted once; oversized and compressed-bomb bodies; malformed ids; future timestamps; full queue answers 503 |
| security | every row of §20.6, a forwarded header, a foreign `Host`, form content type; with and without Spring Security |
| auto-config | sender has no UI, query or store beans; WebFlux sender; invalid `optic.url` |
| end-to-end | three applications: one trace with three service boxes in the right order; receiver restarted while traffic runs |

### 20.11 Milestones

| # | Milestone | Done when |
|---|---|---|
| M20 | Service dimension and the fixes in §20.2 | two services with the same route show as two rows; nothing changes with one service |
| M21 | Sending and receiving (§20.3–§20.6) | a second service appears in the first one's dashboard; stopping the receiver doesn't slow it down |
| M22 | One trace across services, services page (§20.7, §20.8) | a request through three services is one Flow diagram |
| M23 | Local trial with three sample services, docs | start, stop and restart in any order; overhead on a sender recorded in `docs/DECISIONS.md` |
| M25 | Service map (§20.8a) and collapsible navigation | calls between three running services show within seconds; stopping one shows its callers failing |
| M24 | **Later:** database storage (§20.9) | history survives a restart and a crash of the receiver |

Everything is tried locally before anything is pushed. For the trial, the sample app runs three times with different profiles instead of adding new modules.

### 20.12 To verify while building

1. That Jackson 3 is always present on a sender. It comes with `spring-boot-starter-actuator` today; the starter must guarantee it.
2. That the flusher keeps up when a receiver takes data from about 20 busy services.
3. That a sender needs no Thymeleaf at runtime, since the starter still brings it.
4. How `spring.application.name` behaves for tests and for several contexts in one JVM.
