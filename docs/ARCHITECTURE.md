# Architecture

How Codefarm Optic is built, as of `0.2.0-SNAPSHOT`. For the full design see [OPTIC_V1_LLD.md](../OPTIC_V1_LLD.md);
for every place the build differs from it, see [DECISIONS.md](DECISIONS.md).

## The idea in one paragraph

Optic runs **inside** your Spring Boot application. It listens to signals Spring already produces (Micrometer
observations for HTTP requests, OpenTelemetry spans, Logback events, Micrometer meters), aggregates them in
memory, and serves a dashboard at `/optic`. There is no agent, collector, database or second process. Several
services can share one dashboard: one of them receives the data of the others. The price is that data lives only as
long as that JVM; the store SPI is built so a database can be added later without touching collectors or the UI.

## Modules

```mermaid
graph LR
    starter[optic-spring-boot-starter<br/><i>no code, one dependency</i>]
    boot[optic-spring-boot<br/><i>auto-configuration, properties</i>]
    ui[optic-ui<br/><i>controllers, templates, assets</i>]
    core[optic-core<br/><i>model, stores, collectors, queries</i>]
    sample[optic-sample-app<br/><i>demo shop</i>]

    starter --> boot
    starter --> ui
    starter --> core
    boot --> core
    boot -. optional .-> ui
    ui --> core
    sample --> starter
```

| Module | Holds | Depends on |
|---|---|---|
| `optic-core` | Domain records, histograms, store SPI and in-memory stores, collectors, query services, `OpticMetrics` API | Micrometer, OpenTelemetry SDK, Spring context/AOP. No Spring Web, no Boot. |
| `optic-ui` | One controller per page, Thymeleaf templates, vendored HTMX, uPlot and fonts | `optic-core` query types only |
| `optic-spring-boot` | Eight `@AutoConfiguration` classes, `OpticProperties`, the Spring MVC observation handler, security wiring | `optic-core`; `optic-ui`, Logback, AOP and Security as optional |
| `optic-spring-boot-starter` | Nothing but dependencies: core, auto-config, UI, actuator, OpenTelemetry, Thymeleaf, AspectJ starters | — |
| `optic-sample-app` | Orders/products/payments/cart shop with a load generator (`demo` profile) | the starter |

The starter deliberately does **not** bring `spring-boot-starter-webmvc`: the host app chooses its web stack.

## Data flow

```mermaid
flowchart LR
    subgraph app[Your application threads]
        http[HTTP request<br/>Micrometer Observation]
        span[OpenTelemetry span ends]
        log[Logback event]
        meter[Business meters<br/>optic.business=true]
    end

    subgraph collect[Collectors]
        h[OpticHttpObservationHandler]
        e[OpticSpanExporter]
        a[OpticLogbackAppender]
    end

    buf[(SignalBuffer<br/>3 bounded queues)]
    fl[SignalFlusher<br/>thread optic-flusher<br/>every 2s]

    subgraph stores[Store SPI, in-memory in v1]
        ms[(MetricStore)]
        ts[(TraceStore)]
        cs[(ConnectionStore)]
        ls[(LogStore)]
        ir[(InstanceRegistry)]
    end

    q[Query services<br/>percentiles at read time]
    u[/optic UI<br/>Thymeleaf + HTMX + uPlot/]

    http --> h --> buf
    span --> e --> buf
    log --> a --> buf
    buf --> fl
    meter -. sampled each flush .-> fl
    fl --> ms & ts & ls & ir
    ms & ts & ls & ir --> q --> u
```

1. **Collect.** Each collector turns one framework callback into a small immutable `Signal` record and calls
   `SignalBuffer.offer()`. That is the whole cost on the request thread: one `nanoTime()`, one allocation, one
   non-blocking queue offer. If a queue is full the signal is dropped and counted (`optic.buffer.dropped`).
2. **Flush.** One daemon thread, `optic-flusher`, wakes every `optic.flush-interval` (2s). It drains the queues,
   aggregates HTTP signals into 10-second buckets per endpoint (count, client/server errors, exception types,
   latency histogram), samples business meters, records an instance heartbeat, and writes batches to the stores.
   It is the only writer, so stores need almost no locking.
3. **Store.** Every store is bounded: a ring of 360 ten-second slots per series (1 hour), at most 500 series,
   1,000 traces (with separate reservoirs keeping the 200 newest error traces and the 50 slowest), and 10,000
   log lines. When full, the oldest data goes and the drop is counted.
4. **Query.** Query services read raw buckets, re-bucket them to the chosen range (5m/15m/1h/24h), merge the
   histograms and only then compute p50/p95/p99. Percentiles are never stored, so they stay correct when
   merging time slots or, in v2, instances.
5. **Render.** Controllers call one query service and render a template. HTMX re-fetches page fragments every
   3–10 seconds; uPlot draws charts from a small JSON API (`/optic/api/series`).

## Several services

A service with `optic.url` is a **sender**: it has the collectors, buffer and flusher, but no stores, queries or UI.
Any other service is a **receiver**, whether something sends to it or not. The flusher is the same in both; only the
`SignalSink` behind it differs.

```mermaid
flowchart LR
    subgraph s[Sender, optic.url is set]
        sb[(SignalBuffer)] --> sf[SignalFlusher] --> rs[RemoteSink<br/>JDK HttpClient]
    end
    subgraph r[Receiver]
        ic[OpticIngestController<br/>checks access and size] --> iq[(IngestQueue<br/>bounded)] --> rf[SignalFlusher]
        rb[(SignalBuffer)] --> rf
        rf --> ss[StoreSink] --> st[(Stores)]
    end
    rs -- "POST /optic/api/ingest<br/>JSON, gzip" --> ic
```

- **Sending happens on the flusher thread,** never on a request thread. One batch is in flight at a time; until it is
  accepted, data waits in the bounded buffer.
- **A repeated batch counts once:** the receiver remembers the last sequence number of each sender.
- **Calls between services are counted when spans arrive,** in a `ConnectionStore` next to the trace store: traces are
  evicted too soon to draw the service map from them. It pairs both ends of a call, in either order.
- **Stores still have one writer,** because received batches wait in a queue for the receiver's flusher.
- **Clocks differ between machines.** `ClockAlignment` moves a called service into the call that reached it when a trace
  is shown; stored times stay as they are.
- The wire format (`collect.remote.WireBatch`) is separate from the model and has a version of its own.

## The signal sources

| Signal | Hook into Spring | What is kept | Notes |
|---|---|---|---|
| HTTP | `ObservationHandler<ServerRequestObservationContext>` | method, route **pattern** (never the raw URI), status, duration, exception type | `/optic` and actuator requests are excluded by an `ObservationPredicate`. Exceptions handled by `@ExceptionHandler` are still counted (D-008). |
| Traces | `SpanExporter` bean, picked up by Boot's OpenTelemetry auto-config | span tree, timings, status, up to 32 attributes | Sensitive attributes (`password`, `token`, `authorization`, …) masked; URL query strings stripped. Works alongside your own OTLP exporter. |
| Components | AOP interceptor around the application's `@Controller`, `@Service`, `@Repository`, `@Component` and Spring Data beans | one span per call: class, method, component type, duration, exception; never arguments or return values | Child spans of the HTTP span, so they travel the same way as other spans. At most 100 per trace. Classes that can't be proxied safely are skipped and listed on the Config page. |
| Logs | Logback appender `OPTIC` on the root logger | level, logger, thread, message, MDC `traceId`/`spanId`, first 20 stack lines | Re-attached if Boot resets logging. Optic's own library loggers are skipped (D-018). |
| Business | Micrometer meters tagged `optic.business=true` | counter deltas, gauge values, timer counts and latency histograms | Declared through YAML rules (AOP advisor + SpEL), `@Counted`/`@Timed`/`@Observed`, or the `OpticMetrics` bean. |

## The request path page

`TraceQuery` turns the stored spans of one trace into a `RequestPath`; the UI only draws it.

```mermaid
flowchart LR
    s[(TraceStore<br/>flat spans)] --> t[SpanTree<br/>parents and children]
    t --> b[RequestPathBuilder<br/>groups repeats, own time,<br/>where a failure started]
    b --> p[RequestPath]
    p --> steps[Steps view]
    p --> l[FlowLayout] --> d[FlowDiagram<br/>positioned boxes and lines] --> flow[Flow view]
    t --> w[Waterfall view]
```

The server renders the finished diagram for the width the browser reports and for the services that are open. `optic.js`
asks for a new one when either changes, and moves a dot along it. The page therefore works without
JavaScript, and nothing plays by itself when the reader prefers reduced motion.

## Layering inside `optic-core`

```
           model  ◄─────────────┬───────────────┐
             ▲                  │               │
       store.spi  ◄──── store.memory            │
        ▲      ▲                                │
   collect    query  ◄── optic-ui (only this)   │
        ✗ never depend on each other ✗          │
   api ─── wraps MeterRegistry ─────────────────┘
```

These rules are enforced by ArchUnit tests (`ArchitectureTest` in `optic-spring-boot`): collectors write only to
the buffer, only the flusher writes to stores, only query services read them, and the UI sees only
`in.codefarm.optic.query` types. That is what makes v2 possible: a Redis or JDBC store implements four
interfaces and nothing else changes.

## Auto-configuration

| Class | Turns on when | Registers |
|---|---|---|
| `OpticCoreAutoConfiguration` | `optic.enabled` (default true) | buffer, flusher (`SmartLifecycle`), instance identity, self-metrics, startup report; stores and query services, or `RemoteSink` with `optic.url` |
| `OpticHttpAutoConfiguration` | servlet web app + `optic.http.enabled` | observation handler and predicate |
| `OpticTracingAutoConfiguration` | OpenTelemetry SDK present + `optic.traces.enabled` | `OpticSpanExporter`; the trace ID response filter if `optic.traces.response-header` is set |
| `OpticComponentAutoConfiguration` | tracing and AOP present + `optic.traces.components.enabled` | component interceptor and its advisor, context propagation for `@Async` |
| `OpticLoggingAutoConfiguration` | Logback present + `optic.logs.enabled` | appender installer |
| `OpticBusinessAutoConfiguration` | `optic.business.enabled` | `OpticMetrics`, meter sampler, one AOP advisor if YAML rules exist |
| `OpticIngestAutoConfiguration` | servlet web app + `optic.ingest.enabled`, no `optic.url` | endpoint for other services, its access rules, ingest metrics |
| `OpticUiAutoConfiguration` | servlet app + Thymeleaf + `optic.ui.access != DISABLED` | controllers under `optic.ui.path`, asset handler, access control |

- Every bean is declared with `@Bean` and is `@ConditionalOnMissingBean`, so an application can replace any of
  them, for example its own `MetricStore`. No component scanning.
- A feature that can't run (WebFlux, Log4j2) is skipped with one INFO line; the rest keeps working.
- `OpticEnvironmentPostProcessor` adds lowest-precedence defaults, so your settings always win: trace sampling
  at 1.0, observation annotations on, and OTLP export off when no OTLP endpoint is configured (D-013).
- Startup ends with one line: `Optic ready at http://localhost:8080/optic (http metrics, traces, logs, business; store=memory)`.

## UI access

| `optic.ui.access` | Without Spring Security | With Spring Security |
|---|---|---|
| `LOCALHOST` (default) | Servlet filter: loopback clients only, others get 403 | Same as `ROLE` |
| `ROLE` | Startup fails with a clear message | Optic adds a `SecurityFilterChain` for `/optic/**` requiring role `OPTIC`; your app's default chain is kept (D-017) |
| `ANY` | Open, with a startup WARN | Your security rules decide |
| `DISABLED` | No UI | No UI |

## Guarantees

- **Never breaks the host, and costs little.** A recorded component call adds about 1 µs (D-024). No locks, I/O or regex on the request path; failures in collectors,
  SpEL rules or stores are caught, counted under `optic.*` self-metrics and dropped.
- **Bounded memory.** Typically 15–25 MB, about 65 MB with every cap full, up to 130 MB if every trace
  reaches the component limit ([budget](CONFIGURATION.md#memory-budget)).
- **Privacy.** No request bodies, headers, cookies or query strings are stored.
- **Visible health.** Optic's own meters (`optic.buffer.*`, `optic.store.*`, `optic.flush.duration`, tagged
  `optic.internal=true`) show up in your existing metrics export.

## Extension points for v2

- `optic.store.type=redis|jdbc`: new modules implementing `MetricStore`, `TraceStore`, `ConnectionStore`, `LogStore`,
  `InstanceRegistry`. Every record already carries an `InstanceId`, and every query already takes an instance filter.
- Standalone `optic-server`: `optic-ui` + query layer + a shared store, with no collectors.
- Growing past one receiver means replacing the receiver only; `optic.url` and the wire protocol stay (LLD §20.1).
