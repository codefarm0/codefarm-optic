# Decisions

Deviations from `OPTIC_V1_LLD.md` and choices the spec left open. Newest first.

## D-030 · Service map: counted while spans arrive (M25)

The user asked for a page with the dependencies between services that shows only connections seen in real requests
(mockup: `docs/ui/service-map-mockup.html`).

- **Not computed from stored traces.** Those are evicted after 1,000 requests and keep failed ones longer, so rarely used
  connections would vanish and error rates would be too high. A `ConnectionStore` counts each call once, when its spans
  arrive.
- **The two ends of a call arrive separately.** An unmatched one waits up to 30s; at most 20,000 wait per side. More than
  that settles the oldest early, which then may count for the host instead of the service.
- **A call nobody answered counts for the service that answered this caller at the same host before.** Otherwise a service
  that is down would turn into a second, unknown one at the moment the map matters most. If several services answered
  there (a gateway, `localhost`), it counts for the host.
- **The layout is computed in the query layer** like Flow (D-029), and ignores numbers, so boxes stay where they are while
  the page refreshes.
- **The menu state is applied by a small script that is not deferred.** Otherwise a hidden menu would flash open on every
  page. Inline scripts are not allowed (LLD §10.2).

## D-029 · Flow fits the page: services open and close, rows instead of scrolling

The first Flow view scrolled sideways for three services. The user asked for a diagram that fits one page, with services
that can be collapsed and selected (mockup: `docs/ui/service-flow-mockup.html`).

- **The layout stays in the query layer** and gets the available width as a parameter. Doing it in JavaScript would leave
  no diagram without it and move the hardest logic out of reach of the unit tests. The price is one extra request when the
  page is not 1080px wide.
- **All calls of a service move to the next band together** when one of them doesn't fit. That keeps the space to the
  right of the box free, so no line has to cross another box.
- **Selecting a service uses the id of its `SERVER` span,** and selecting a call the id of its `CLIENT` span. No new URL
  parameter, and a service that is called twice stays two services.
- **A service that reported no `SERVER` span** (a consumer, or a trace that is still arriving) is identified by its first
  step, and selecting it shows that step.
- **The limit of 30 steps counts per service,** otherwise opening one service would hide classes of another.
- **On phones a diagram that is still too wide is scaled down.** Steps stays the default view there.

## D-028 · Trial with several services (M23)

Apple M4 Pro (12 cores), Java 26, Spring Boot 4.2.0, everything on one machine that was **not idle** (load average
5–8). Rounds of both variants alternated.

**Three sample services as separate processes,** started, stopped, killed (`kill -9`) and restarted in several orders,
the receiver also under traffic. All 850 requests counted at the last service
showed up exactly once, including those sent while the receiver was down. A sender that is killed loses what it had not
sent yet, and a killed receiver loses its history.

**Overhead on a sender,** compared with the same application running its own dashboard. Each request has 20 component
calls:

| Case | p50 added | p99, sender / own dashboard |
|---|---|---|
| 500 req/s | -8 µs (-28 to +18 across 6 rounds) | 572 / 807 µs |
| One connection flat out | 0 µs (-4 to +19 across 8 rounds) | 328 / 366 µs |
| 500 req/s, receiver killed | +4 µs (-3 to +23 across 4 rounds) | 1282 / 412 µs |

- **The median shows no difference.** The p99 values varied by several hundred µs between runs, in both directions, so
  they prove nothing, including the high one with the receiver down.
- **Sending costs about 10 µs of CPU per record** on the flusher thread, not on request threads.
- **At 500 req/s (10,500 spans/s) nothing was dropped** on the way from sender to store.

**20 busy services** (LLD §20.12): simulated senders delivered 824,000 records in 24 s, about 34,000 per second. The
receiver accepted all of them, dropped none, and needed 36 ms per flush on average (57 ms at most) with a 512 MB heap.
It keeps only the newest 1,000 traces, so at that rate a trace is gone within a second: raise `optic.traces.max-traces`.

**The sample app** calls other services only in the profiles `orders` and `payments`. Run as a single application, an
order therefore shows one more step, `RemotePayments.charge`, that does nothing.

**Not covered:** real network latency, containers, and machines whose clocks differ (tested with fixture data only).

## D-027 · One trace across services: rules the design left open (M22)

- **Clocks are compared by host.** Instances on one host share a clock, so their spans are never moved. A service that
  runs longer than the call that reached it (its caller timed out) stays where it is as long as it starts inside it.
- **Every call is corrected on its own.** A wrong clock in one service does not move the services behind it.
- **`Waiting for other services`** counts the network calls of the service that received the request only.
- **The Instances page also lists silent instances,** until the metric retention removes them. An instance that reported
  before its web server knew its port is replaced once the port is known.

## D-026 · Sending to another Optic: what differs from the design (M21)

- **Jackson 3 is a direct dependency of `optic-core`.** LLD §20.12 expected it from `spring-boot-starter-actuator`,
  which does not bring it in Boot 4.2. Servlet applications have it through `spring-boot-starter-webmvc` already.
- **Repeated batches are recognised by a random sender id,** not by the instance's start time. Two contexts in one JVM
  share the start time, and applications without a web port on one host share the instance key.
- **A record with an invalid id, value or time is left out and counted;** only a batch that can't be read is refused.
  One bad record would otherwise cost up to 5,000 good ones. Log lines with an unknown trace id format are kept without
  the id, because the MDC key is configurable.
- **Batches over 8 MB are halved until they fit,** so long log lines never lead to a 413.
- **Buckets are moved to the receiver's bucket start.** `BucketRing` would otherwise overwrite the first of two 5-second
  buckets that share a 10-second slot.
- **Stopping no longer waits for a running flush** to give up its lock. A sender interrupts the request and repeats it
  in the final flush, which has 2 seconds.
- **`FlushHook` became `SampleSource`,** which returns samples, and `InstanceHeartbeat` is gone: the instance is part of
  every `FlushBatch`.

## D-025 · Finding traces and logs when several services share a store (M20)

LLD §20.2 left two points open:

- **Which service does a trace belong to?** `TraceSummary` lists every request in the trace, not only the root's. A
  service or route filter matches if any of them does, so filtering by `payments` finds the checkout that called it.
- **Log order.** Services deliver their lines in batches, so arrival order is no longer time order, and the page cursor
  is a timestamp. `InMemoryLogStore` now sorts by time when reading, and pages stay complete. A search therefore looks
  at every stored line (10,000 by default).

A trace holds spans of at most 50 applications. The span limit is per application now, and without this a client that
reuses one trace id could grow a trace without end.

## D-024 · Final benchmark of the request path (M19)

Apple M4 Pro (12 cores), Java 26, Spring Boot 4.2.0. **The machine was not idle** as LLD §19.13 asks: other programs
used about 15% of the CPU (load average 7–10). "Off" and "on" rounds therefore alternated against the same background.
Every budget in LLD §19.10 is met with enough margin that an idle machine would not change the outcome.

| Case | Budget | Measured |
|---|---|---|
| Sampled call, tight loop | ≤ 2 µs mean | 0.32 µs |
| Unsampled call, tight loop | ≤ 0.5 µs mean | 0.04 µs |
| Request with 20 component calls, 500 req/s | ≤ 100 µs added at p50 | 20 µs (17–24 across 8 rounds); p99 +40 µs |
| Same request, one connection flat out | same | 16 µs (12–28 across 10 rounds); p99 +28 µs |

- **Failures** cost 7–12 µs for each component they pass through when sampled, 1.2 µs when not. No budget was set.
- **Dropped spans:** none at 500 req/s with 21 spans each (10,500 spans/s). Flat out, about 15,000 req/s, the buffer
  drops spans as designed, so that row includes less storing work than a real load would.
- **Memory:** 310–350 B of live heap per component span (two runs, about 21,000 extra spans each). The formulas keep
  ~600 B, because HTTP and failed spans carry more attributes and messages.
- **Method:** tight loop: 3 JVM runs, 10 measured rounds of 100,000 iterations after warm-up, no span export. Requests: two
  JVMs that differ only in `optic.traces.components.enabled`, 12,000 (paced) and 30,000 (flat out) requests each.

**Not covered:** concurrent connections, and a large real application (see D-021).

## D-023 · Request path page: choices the spec left open (M16–M18)

- **One more summary rule.** An exception that became an error response (for example a 404 from `@ExceptionHandler`)
  gets its own sentence, between "failed" and "handled".
- **The time split** is shown only when the trace has network calls.
- **Flow draws a `SERVER` span as a step** when it makes network calls itself or has no steps; otherwise its box would
  be empty. Local steps inside a network call are drawn next to it.
- **Each run of omitted neighbours** becomes one "+n more" box, so the order of calls stays readable.
- **Repeats are merged only for the same host,** otherwise calls to two services would look like one.
- **Steps is rendered from a flat list with depths,** not a recursive fragment: Thymeleaf allows 100 nested fragments,
  and a path can be deeper. Indentation stops after ten levels.
- **The header filter is configured with tracing,** not with HTTP metrics, so it works when metrics are off.
- **A handled failure of a network call still marks the trace "Error"** in lists and the title, as in v1 (LLD §19.6 exempts only
  component spans), while the summary says that the request succeeded.

**Still unproven:** `WebClient` and declarative HTTP clients.

## D-022 · Async work shares the component limit of its trace (M15)

- **The budget crosses threads**, unlike LLD §19.5 first said. A Micrometer span restores the OpenTelemetry context it
  was created in, and that context holds the budget. One limit per trace is also the better behaviour, so it stays.
  Calls dropped after the outermost component has returned are counted in the `optic.components.dropped` metric, but
  can no longer be added to that component's span.
- **Boot 4.2.0 registers no span `ThreadLocalAccessor`**, only Micrometer's `Observation` accessor is loaded
  (LLD §19.14, item 2). Optic adds one, and backs off when one with the same key exists.
- **Two Optic applications in one JVM** (for example cached test contexts) share the first one's accessor. When that
  application closes, async work in the other attaches to the HTTP span again until it restarts. Accepted: avoiding it
  needs static reference counting.

## D-021 · Request path trial ran on the sample app (M14)

LLD §19.13 asks for a real application. The project owner chose `optic-sample-app` instead, so the trial confirms
correctness and cost, but not coverage of a large codebase.

**Coverage:** nine requests (success, 400, 404, 500, 504, demo endpoints) were compared with the code. Every component
call appeared once, in order, with the right failure. All 10 components that a request can reach were traced;
only the `@SpringBootApplication` class was skipped (`@Configuration`). No change to the rules in LLD §19.3.

| Measurement | Off | On |
|---|---|---|
| Startup, sample app (median of 8) | 1.77 s | 1.71 s (no measurable difference) |
| Startup, plus 300 generated services (median of 8) | 2.05 s | 2.51 s (≈ 1.5 ms per bean) |
| `POST /api/orders`, p50 / p99 | 78 / 165 µs | 80 / 188 µs |
| `GET /api/products`, p50 / p99 | 59 / 116 µs | 62 / 140 µs |

Latency: 12 alternating rounds of 3,000 requests, one connection, every request sampled, Apple M4 Pro, load average
about 5. Each of these requests records only two component spans.

**For M16:** `@Observed` methods have no `optic.component` attribute, so Steps can't show their component type.

**Still unproven:** Spring Data repositories and HTTP client proxies in a full application, `@Bean`-declared classes
without a stereotype, `@Async`, security and other third-party proxies, and Kotlin. Try a real application before
releasing 0.2.0.

## D-020 · Request path capture: details the spike did not cover (M13)

- **The component limit is capped, not rejected.** LLD §19.9 wants `optic.traces.components.max-per-trace` below
  `max-spans-per-trace`. Failing startup would break applications that already set a small `max-spans-per-trace`
  and never set the new property, so the value is lowered to `max-spans-per-trace - 1` instead.
- **Two more skip rules** (LLD §19.3): private methods Spring calls itself, such as a private `@EventListener` or
  `@GetMapping`, and package-private methods inherited from another package. Neither works on a class proxy.
- **Interfaces are checked with their parents.** The spike only looked at interfaces a class names directly and
  missed, for example, an `Advice` implemented through `MethodInterceptor`.
- **`spring.aop.auto=false` counts as interface proxies**, because Spring then no longer forces class proxies.
- **Extra self-metric `optic.components.failures`** for "caught and counted" in LLD §19.4.
- **Cost** (Apple M4 Pro, load average 7, best of 8 runs, five nested calls): about 0.3 µs per sampled call, 0.04 µs
  unsampled, 7–12 µs per component a failure passes through. The final benchmark is M19.

## D-019 · A request root replaces a stored span at the cap instead of exceeding it (M12)

The first draft of LLD §19.6 always accepted root spans, even when a trace had reached
`optic.traces.max-spans-per-trace`. Callers choose the trace id through `traceparent`, so a client that reuses one
id would add a `SERVER` span per request without limit. `TraceEntry` therefore drops one stored span to make room:
the earliest arrival, which is a leaf because children end first, and a failed span only if nothing else is left.
If only roots are stored, the new one is dropped. Either way it counts in `optic.store.spans.dropped`.

## D-018 · Log capture skips only Optic's library packages (M8)

LLD §8.4 says to skip every logger starting with `in.codefarm.optic`. That also skipped the sample app
(`in.codefarm.optic.sample`) and would skip any user code under the same prefix. `OpticLogbackAppender`
skips only Optic's own library packages (`api`, `autoconfigure`, `collect`, `histogram`, `instance`, `model`,
`query`, `store`, `ui`), which is enough to prevent feedback loops.

## D-017 · UI auto-configuration runs after Boot's servlet security auto-configurations (M10)

Not in LLD §12.2. If Optic's `SecurityFilterChain` (for `ROLE`/`LOCALHOST` with Security present) is defined
before `ServletWebSecurityAutoConfiguration` and `ManagementWebSecurityAutoConfiguration`, Boot sees a chain
and backs off its default one, which would leave the rest of the host app unprotected. Ordering after them
keeps the host's default chain. Covered by `OpticUiSecurityTest`.

## D-016 · No ordering between tracing and Boot's OpenTelemetry auto-configuration (M7)

LLD §12.2 asks for `OpticTracingAutoConfiguration` to run before Boot's OpenTelemetry tracing
auto-configuration. That ordering creates an auto-configuration cycle through the meter registry
auto-configurations. It isn't needed: Boot 4.2 collects `SpanExporter` beans through an `ObjectProvider` when
the span processor is created, after all bean definitions exist.

## D-015 · Maven Central publishing with com.vanniktech.maven.publish

Gradle has no official Central Portal plugin, so library modules use `com.vanniktech.maven.publish`
(0.37.0) in `optic.java-library`. It adds the Javadoc jar (the earlier no-Javadoc-jar decision is reversed:
Central requires one), POM metadata (Apache-2.0, SCM, developer) and signing. Signing is applied only when a
key is configured, so `publishToMavenLocal` keeps working without GPG. Releases are uploaded by
`.github/workflows/release.yml` on a `v*` tag and stay in the portal until published by hand, because a
release on Central can never be changed or deleted.

Snapshots are published by `.github/workflows/snapshot.yml`, started by hand. The same Gradle task sends a `-SNAPSHOT`
version to Central's snapshot repository without the portal's review step, so the workflow refuses any other version.

## D-014 · `optic-spring-boot` compiles non-incrementally (M11)

With Gradle's incremental compilation, an unchanged `OpticProperties` reaches `spring-boot-configuration-processor`
as a class file without Javadoc and the generated metadata silently loses every property description (IDE help
text, `docs/CONFIGURATION.md`). The module is small, so it always compiles fully.

## D-013 · OTLP export off by default when no endpoint is configured (M11, resolves the M1 open question)

`spring-boot-starter-opentelemetry` (required by LLD §3.2) pushes metrics, traces and logs to `localhost:4318`.
Without a collector that logs a warning every minute, which breaks "add one dependency, open /optic".
`OpticEnvironmentPostProcessor` therefore defaults `management.otlp.{metrics,tracing,logging}.export.enabled=false`
at lowest precedence, but only when no OTLP endpoint property or `OTEL_EXPORTER_OTLP_*ENDPOINT` variable exists.
Anyone who points at a collector, or sets the switches, gets Boot's normal behaviour.

## D-012 · Config-driven pointcuts validated with AspectJ's parser (M9)

Spring 7's `AspectJExpressionPointcut` treats an unparsable expression as "matches nothing" and only logs at debug.
LLD §8.5 requires invalid pointcuts to fail startup naming the rule, so `BusinessMetricRegistrar` parses every
expression with `org.aspectj.weaver.tools.PointcutParser` first and wraps failures in
`Invalid pointcut for Optic business metric '<name>'`.

## D-011 · `BusinessMetricQuery` instead of `BusinessQuery` (M9)

LLD §9 names the query service `BusinessQuery`, which clashes with the store SPI record
`store.spi.BusinessQuery` (LLD §6). The service is `query.BusinessMetricQuery`.

## D-010 · Timer histograms: exact for config rules, mean-based otherwise (M9)

LLD §8.5 suggests converting Micrometer `HistogramSnapshot`s. Micrometer 1.18 timers use
`TimeWindowFixedBoundaryHistogram`, whose bucket counts rotate, so deltas between flushes are wrong.
Config-driven timers therefore also record into an Optic-side `LatencyHistogram.Recorder` (`BusinessTimings`),
giving exact percentiles. All other timers (`OpticMetrics.timer`, `@Timed`, `@Observed`) use the monotonic
count/total-time deltas and become single-bucket (mean) histograms, which is the LLD's documented fallback.

## D-009 · Query layer owns its input/output types (M6–M8)

LLD §3.1 says the UI talks only to `query..` types, but §9 had query methods taking `store.spi.InstanceFilter`,
`TraceSearch`, `LogSearch` and returning `LogPage`. The query layer now has its own records:
`InstanceScope`, `TraceCriteria`/`TraceRow`/`TraceView`/`WaterfallSpan`, `LogCriteria`/`LogLines`/`LogLine`.
ArchUnit enforces that `ui..` never depends on `store..`.

## D-008 · Exceptions handled by `@ExceptionHandler` are still counted (M6)

The `http.server.requests` observation only carries exceptions that escaped the request. Optic also reads
`DispatcherServlet.EXCEPTION_ATTRIBUTE`, so a `PaymentTimeoutException` mapped to 504 shows up under
"errors by type". Server spans with a 5xx status are marked as errors for the same reason.

## D-007 · Properties validated in compact constructors, not `@Validated` (M3)

LLD §12.1 asks for `@Validated` + Jakarta constraints. That needs a Bean Validation provider on the host
classpath, which the starter does not pull in (and `@Validated` without a provider silently validates nothing).
Each `OpticProperties` record validates itself in its compact constructor instead; invalid values fail startup
with a binding error naming the property (e.g. `optic.metrics.retention`).

## D-006 · Spring MVC observation handler lives in `optic-spring-boot`, not `optic-core` (M4)

LLD §4.1/§8.2 place `OpticHttpObservationHandler` and the predicate in `optic-core/collect/http`, but they need
Spring Web's `ServerRequestObservationContext`, and LLD §3.1 forbids Spring Web in core. Split:
`optic-core` → `collect.http.HttpRecorder` (route/status/exception rules, web-free, unit-tested);
`optic-spring-boot` → `autoconfigure.http.OpticHttpObservationHandler` + `OpticObservationPredicate`
(thin Spring MVC adapters, `compileOnly` Spring Web + Servlet API).

## D-005 · Auto-configuration module named `optic-spring-boot` (M1)

LLD §3 called it `optic-autoconfigure`. The Spring Boot 4.2 reference ("Creating Your Own Starter") names the
auto-configuration module `acme-spring-boot` and the starter `acme-spring-boot-starter`, so we follow that:
`optic-spring-boot` + `optic-spring-boot-starter`. The Java package stays `in.codefarm.optic.autoconfigure`.

## D-004 · Imports ordered by Palantir Java Format (M1)

Palantir Java Format sorts imports itself (static first, then everything else in ASCII order). A custom
Spotless `importOrder` would fight it and the IDE plugin, so the formatter owns import order.

## D-003 · `--release 21` instead of a strict Gradle toolchain (M1)

LLD §2 asks for Java 21. The build compiles with `options.release = 21` on whatever JDK ≥ 21 runs Gradle,
instead of `java.toolchain`, so nobody has to download a separate JDK 21. CI runs on Temurin 21, which
guarantees the code also *runs* on 21.

## D-002 · Gradle (Kotlin DSL) instead of Maven (M1)

Project decision. Multi-project build with `build-logic` convention plugins and a version catalog
(`gradle/libs.versions.toml`). Library modules import the Spring Boot BOM as a `platform`; only
`optic-sample-app` applies the Spring Boot plugin. Optional dependencies are `compileOnly` +
`testImplementation`. See LLD §3.2.

## D-001 · Spring Boot 4.2.0 instead of 4.1.x (M1)

LLD §2 says "4.1.x, move to 4.2 when GA". 4.2.0 is GA, so we start on it. Verified in the 4.2.0 BOM:
`spring-boot-starter-webmvc`, `-actuator`, `-opentelemetry`, `-thymeleaf`, `-aspectj`, `-security`,
`-webmvc-test`, `spring-boot-autoconfigure-processor`, `spring-boot-configuration-processor` all exist.
Managed versions of note: Spring Framework 7.1.0, Micrometer 1.18.0, OpenTelemetry 1.68.0, Logback 1.6.6,
JUnit Jupiter 6.1.3, Thymeleaf 3.1.7 (`thymeleaf-spring6`).
