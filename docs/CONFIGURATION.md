# Configuration

Everything Optic does can be tuned under `optic.*`. Every property has a sensible default; most applications set
nothing. Your IDE autocompletes these properties from the generated configuration metadata.

## Properties

<!-- Generated from optic-spring-boot's spring-configuration-metadata.json. Regenerate when properties change. -->

| Property | Default | Description |
|---|---|---|
| `optic.buffer.http-capacity` | `20000` | Maximum buffered HTTP measurements between flushes. |
| `optic.buffer.log-capacity` | `10000` | Maximum buffered log events between flushes. |
| `optic.buffer.span-capacity` | `40000` | Maximum buffered spans between flushes. |
| `optic.business.enabled` | `true` | Whether business metrics are collected. |
| `optic.business.max-tag-values` | `50` | Maximum distinct values per tag per metric; further values become "other". |
| `optic.business.metrics` |  | Config-driven business metric rules. |
| `optic.enabled` | `true` | Whether Optic is enabled. |
| `optic.flush-interval` | `2s` | Time between two flushes of buffered signals to the stores. |
| `optic.http.enabled` | `true` | Whether HTTP server requests are measured. |
| `optic.http.exclude-actuator` | `true` | Whether requests to actuator endpoints are excluded. |
| `optic.ingest.enabled` | `true` | Whether this Optic accepts data from services whose optic.url points to it. |
| `optic.logs.buffer-size` | `10000` | Number of most recent log records kept. |
| `optic.logs.enabled` | `true` | Whether log events are captured. |
| `optic.logs.mdc-span-id-key` | `spanId` | MDC key holding the span id. |
| `optic.logs.mdc-trace-id-key` | `traceId` | MDC key holding the trace id. |
| `optic.logs.min-level` | `INFO` | Lowest level captured. |
| `optic.metrics.enabled` | `true` | Whether metrics are collected. |
| `optic.metrics.max-connections` | `500` | Maximum number of connections between services shown on the service map. |
| `optic.metrics.max-series` | `500` | Maximum number of stored series (endpoint or business metric per instance). |
| `optic.metrics.resolution` | `10s` | Size of one time bucket; at least 1s. |
| `optic.metrics.retention` | `1h` | How long buckets are kept; at least the resolution. |
| `optic.redact.attribute-patterns` | `(?i).*(password|secret|token|authorization|cookie).*` | Regular expression; span attributes whose key matches are replaced with "***". |
| `optic.store.type` | `MEMORY` | Store implementation. |
| `optic.token` |  | Shared secret between services and the Optic they send to; use the same value on both sides. |
| `optic.traces.components.enabled` | `true` | Whether calls to application components are recorded as spans. |
| `optic.traces.components.max-per-trace` | `100` | Maximum number of component spans recorded per trace; kept below max-spans-per-trace. |
| `optic.traces.components.packages` |  | Comma-separated list of packages whose components are recorded; the application's own packages when empty. |
| `optic.traces.enabled` | `true` | Whether finished spans are captured. |
| `optic.traces.keep-errors` | `200` | Number of most recent error traces kept in addition to recent traces. |
| `optic.traces.keep-slowest` | `50` | Number of slowest traces kept in addition to recent traces. |
| `optic.traces.max-spans-per-trace` | `200` | Maximum number of spans kept per trace and service. |
| `optic.traces.max-traces` | `1000` | Maximum number of recent traces kept. |
| `optic.traces.response-header` |  | Response header that carries the trace id, for example "X-Trace-Id"; no header when unset. |
| `optic.ui.access` | `LOCALHOST` | Who may open the UI. |
| `optic.ui.enabled` | `true` | Whether the UI is served. |
| `optic.ui.path` | `/optic` | Base path of the UI; must start with "/". |
| `optic.ui.role` | `OPTIC` | Role required when access is "role". |
| `optic.url` |  | Address of the Optic that receives this service's data, for example "http://localhost:8080/optic"; this service then runs no dashboard of its own. |

### Business metric rules (`optic.business.metrics[]`)

| Field | Default | Description |
|---|---|---|
| `name` | | Metric name, e.g. `orders.placed`. |
| `type` | `counter` | `counter` or `timer`. Gauges are declared with `OpticMetrics.gauge(...)`. |
| `pointcut` | | AspectJ pointcut selecting the measured methods. Invalid expressions fail startup naming the rule. |
| `when` | | Optional SpEL condition evaluated after the method returns. Can use `#args`, `#result`, `#method` and parameter names. |
| `tags` | `{}` | Tag name to SpEL expression. Values beyond `optic.business.max-tag-values` collapse to `other`; failing expressions become `unknown`. |
| `record-failures` | `false` | Also record calls that throw, with tag `outcome=error` (`outcome=success` otherwise). |

## Examples

### Typical production setup

```yaml
optic:
  ui:
    access: ROLE        # requires spring-boot-starter-security
    role: OPS           # users need ROLE_OPS
  logs:
    min-level: WARN
management:
  tracing:
    sampling:
      probability: 0.1  # Optic defaults to 1.0, which is right for development only
```

### Business metrics three ways

```yaml
optic:
  business:
    metrics:
      - name: orders.placed
        type: counter
        pointcut: "execution(* com.shop.order.OrderService.place(..))"
        when: "#result != null"
        tags:
          channel: "#args[0].channel()"
      - name: payment.duration
        type: timer
        pointcut: "execution(* com.shop.payment.PaymentClient.charge(..))"
        record-failures: true
```

```java
@Counted(value = "catalog.views", extraTags = {"optic.business", "true"})
public List<Product> all() { ... }
```

```java
opticMetrics.counter("signups.completed", "plan", plan).increment();
opticMetrics.gauge("cart.open", carts, Carts::openCount);
```

### Request path (component spans)

Each trace shows the Spring components the request went through (`@Controller`, `@Service`, `@Repository`,
`@Component` and Spring Data repositories), as one span per call. Method arguments and return values are never recorded.

```yaml
optic:
  traces:
    components:
      packages: com.shop, com.billing   # default: the package of your @SpringBootApplication class
```

- Calls that don't pass through a Spring proxy are not visible: private and static methods, `this.method()`, and
  objects created with `new`.
- Classes that can't be proxied safely are skipped, for example `final` classes, records, and classes with `final`
  methods or non-private fields.
- Work on other threads is recorded only when the application propagates its context. For `@Async` methods and Boot's
  task executor, set `spring.task.execution.propagate-context=true`: they then appear under the component that started
  them. Optic leaves this off because it changes how your tasks run. Your own executors need a
  `ContextPropagatingTaskDecorator` or similar.
- Component spans are ordinary spans, so a configured OTLP exporter sends them too, which can raise the bill of a
  tracing vendor. Set `optic.traces.components.enabled=false` to switch them off.
- The cost is about 1 µs per component call on a request thread: 20 µs for a request with 20 calls. An exception costs
  about 10 µs for each component it passes through.
- The Config page lists the skipped classes with the reason.
- HTTP client calls are shown as network calls when the client is built from Boot's `RestClient.Builder`; a plain
  `RestClient.create()` is not seen. Database calls have no span, so their time counts as time inside your application.

### One Optic for several services

One service runs Optic. Every other service names it and then has no dashboard and stores nothing itself:

```yaml
# every service except the one with the dashboard
spring:
  application:
    name: payments                        # the name shown in Optic
optic:
  url: http://localhost:8080/optic
```

The service without `optic.url` needs no configuration. It accepts data from the same machine, and shows a service
selector, a Services page and a Service map as soon as a second service reports.

**From another machine or a container** both sides need the same token. Containers count as other machines, also with
Docker Compose:

```yaml
optic:
  token: ${OPTIC_TOKEN}
```

Use HTTPS when the data crosses a network you don't trust. `optic.ingest.enabled=false` refuses data from other
services altogether.

What to know:

- **Starting order doesn't matter.** A service that can't reach Optic keeps working. It holds its data until its buffers
  are full, which it then drops and counts (`optic.buffer.dropped`). HTTP metrics are kept for 5 minutes.
- **Restarting the service with the dashboard loses the history of all services,** because data is kept in memory.
- **One trace across services** needs callers that use Boot's `RestClient.Builder` (add
  `spring-boot-starter-restclient`). `RestClient.create()` doesn't pass the trace ID on.
- **Traces take up to 10 seconds to be complete:** OpenTelemetry holds spans for up to 5 seconds, then both sides flush.
- **The first service decides about sampling.** If it doesn't sample a request, no service records it.
- **Limits are shared.** `optic.metrics.max-series`, `optic.metrics.max-connections`, `optic.traces.max-traces` and `optic.logs.buffer-size` on the
  service with the dashboard hold the data of all services: raise them, and its heap, when you connect many.
- **Settings stay with each service,** for example the captured log level and the redaction patterns, which apply before
  data is sent. If a service uses a larger `optic.metrics.resolution`, its charts are that much coarser; the Instances
  page shows the size.
- **Upgrade the service with the dashboard first.** It understands older senders, not newer ones.
- **It is meant for a development machine or a small group of services,** not for hundreds.

### Finding a trace by its ID

Paste a trace ID from a log line into "Open a trace by ID" on the Traces page. To give callers the ID, name a header:

```yaml
optic:
  traces:
    response-header: X-Trace-Id   # on every traced response, errors included
```

Optic keeps the trace ID of an incoming `traceparent` header and follows its sampling decision. On public endpoints,
strip `traceparent` at the gateway: otherwise outside callers can choose trace IDs and force sampling.

### Turning features off

```yaml
optic:
  traces:
    enabled: false      # keep metrics and logs, skip span capture
  ui:
    access: DISABLED    # collect data but serve no UI (e.g. until v2's standalone server)
```

## Defaults Optic adds

Optic adds a lowest-precedence property source, so any value you set wins:

| Property | Optic default | Why |
|---|---|---|
| `management.tracing.sampling.probability` | `1.0` | Boot samples 10% of requests by default; a development dashboard should show every request. **Lower it in production.** |
| `management.observations.annotations.enabled` | `true` | Enables `@Counted`, `@Timed` and `@Observed`, used for annotation-driven business metrics. |

| `management.otlp.{metrics,tracing,logging}.export.enabled` | `false`, **only when no OTLP endpoint is configured** | `spring-boot-starter-opentelemetry` would otherwise push to `localhost:4318` and log a warning every minute when no collector runs. Optic captures everything in-process. Configure any OTLP endpoint (`management.otlp.*`, `management.opentelemetry.*`, or `OTEL_EXPORTER_OTLP_*ENDPOINT`) and Boot's normal export applies. |

## UI access (`optic.ui.access`)

| Value | Without Spring Security | With Spring Security |
|---|---|---|
| `LOCALHOST` (default) | Only loopback clients (`127.0.0.1`, `::1`); others get 403. Behind a reverse proxy, set `server.forward-headers-strategy` so the real client address is used. | Same as `ROLE`. |
| `ROLE` | Startup fails: Spring Security is required. | Optic adds a `SecurityFilterChain` for `optic.ui.path/**` (order `HIGHEST_PRECEDENCE + 10`, HTTP Basic) requiring `optic.ui.role`. Boot's default chain for the rest of the app is kept. A chain of your own with higher precedence for the same path wins. |
| `ANY` | No restriction, with a startup WARN. | Optic adds nothing; your security rules decide. |
| `DISABLED` | No UI. Data is still collected. | No UI. |

Optic never records request bodies, headers, cookies or query strings. Span attributes whose key matches
`optic.redact.attribute-patterns` are replaced with `***`, and query strings are removed from URL attributes.

## Memory budget

All stores are bounded. Typical applications (up to ~50 endpoints) use about **15–25 MB**; with every default cap
full the worst case is about **65 MB** at ~20 spans per trace. Requests that cross many components store more spans:
if every trace reaches the 100-component limit, the total is about **130 MB**. On small heaps lower `optic.traces.max-traces`, `optic.traces.components.max-per-trace` or the sampling probability.

| Store | Formula | Defaults |
|---|---|---|
| Metrics | `series × (retention / resolution) × ~250 B` | 500 series × 360 slots × 250 B ≈ **45 MB** when the series cap is full; a 30-endpoint app ≈ **3 MB** |
| Connections | `connections × (retention / resolution) × ~300 B`, plus calls waiting for the other side | three services: < 1 MB; 60 connections called all the time ≈ **6 MB**; about **55 MB** more if 500 connections are |
| Traces | `(max-traces + keep-errors + keep-slowest) × spans per trace × ~600 B` | ~1,000 traces × ~20 spans × 600 B ≈ **12 MB**; ≈ **76 MB** if every trace reaches the 100-component limit (component spans are smaller, about 350 B, so this is an upper estimate) |
| Logs | `buffer-size × ~600 B` | 10,000 × 600 B ≈ **6 MB** |
| Buffers | `capacity × ~150 B` while waiting for the next flush (normally almost empty) | < 1 MB in steady state; a completely full span buffer briefly holds 40,000 × ~600 B ≈ **24 MB** |

When a cap is reached Optic drops new data and counts it instead of growing: watch `optic.buffer.dropped`,
`optic.store.series.dropped`, `optic.store.connections.dropped` and `optic.store.spans.dropped` (all tagged `optic.internal=true`).

## Optic's own metrics

| Meter | Meaning |
|---|---|
| `optic.buffer.dropped{signal}` | Signals dropped because a buffer was full. |
| `optic.buffer.size{signal}` | Signals waiting for the next flush. |
| `optic.flush.duration` | Time taken by one flush. |
| `optic.store.write.failures{store}` | Failed store writes (data dropped, application unaffected). |
| `optic.store.series` / `optic.store.series.dropped` | Metric series stored / rejected by `optic.metrics.max-series`. |
| `optic.store.connections` / `optic.store.connections.dropped` | Connections between services stored / calls not counted because of `optic.metrics.max-connections`. |
| `optic.store.traces` / `optic.store.spans.dropped` | Traces kept / spans dropped by `optic.traces.max-spans-per-trace`. |
| `optic.components.dropped` | Component calls not recorded because the trace reached `optic.traces.components.max-per-trace`. |
| `optic.components.failures` | Component calls not recorded because of an error (application unaffected). |
| `optic.store.logs` | Log records kept. |
| `optic.remote.sent` / `optic.remote.failures` / `optic.remote.dropped` | With `optic.url`: records delivered / failed attempts, including ones repeated later / records refused or too old. |
| `optic.ingest.batches{outcome}` | Batches from other services, `accepted` or `refused`. |
| `optic.ingest.records.rejected` | Records from other services left out because they were invalid, too old or in the future. |
| `optic.business.eval.failures{metric}` | SpEL evaluation failures in config-driven business metrics. |
