# Codefarm Optic

> **Trace it. Fix it. Ship it.**

[![Maven Central](https://img.shields.io/maven-central/v/in.codefarm.optic/optic-spring-boot-starter)](https://central.sonatype.com/artifact/in.codefarm.optic/optic-spring-boot-starter)
[![CI](https://github.com/codefarm0/codefarm-optic/actions/workflows/ci.yml/badge.svg)](https://github.com/codefarm0/codefarm-optic/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

Embedded observability for Spring Boot. Add one dependency, open `/optic`, and see throughput, latency, errors,
logs, traces and business metrics for your application, with no agent, collector or extra infrastructure.

| Page | What you get |
|---|---|
| **Overview** | Requests per minute, p50/p95/p99 latency, error rate, latency chart, errors by type, busiest endpoints, business metrics |
| **Services** | Every service that reports here, with requests, latency, errors and last contact (0.2.0, shown when there is more than one) |
| **Service map** | Which services call each other, drawn from recorded requests, with calls per minute, times and errors (0.2.0, shown when there is more than one service) |
| **Endpoints** | RED metrics per route, sortable; per-endpoint charts, responses by outcome, top exceptions, slowest traces |
| **Traces** | Recent, slowest and failed traces; the path of each request through your components as an animated diagram, nested steps or waterfall; the trace's own log lines |
| **Logs** | Live tail with level, text and trace-id filters; every line links to its trace |
| **Business** | Your own counters, gauges and timers (config rules, annotations or code) |
| **Instances / Config** | Running instances, effective configuration, which features are active and why |

## Requirements

- Java 21+
- Spring Boot 4.2 with Spring MVC (servlet). WebFlux applications start normally; Optic skips HTTP metrics and the UI and says so in one log line.
- Logback for log capture (Boot's default). With Log4j2 everything except log capture works.

## Quick start (3 steps)

**1. Add the starter** from Maven Central.

Gradle:

```kotlin
dependencies {
    implementation("in.codefarm.optic:optic-spring-boot-starter:0.1.0")
}
```

Maven:

```xml
<dependency>
  <groupId>in.codefarm.optic</groupId>
  <artifactId>optic-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

**2. Run your application** as usual. Optic logs one line when it is ready:

```
Optic ready at http://localhost:8080/optic (http metrics, traces, logs, business; store=memory)
```

**3. Open <http://localhost:8080/optic>** and send your app some traffic. The pages fill in within seconds.

By default the UI only answers requests from `localhost`. With Spring Security on the classpath it requires the
`OPTIC` role instead. See [UI access](docs/CONFIGURATION.md#ui-access-opticuiaccess).

## Try a snapshot

Unreleased changes are published by hand as snapshots. They can change or break at any time and are deleted after
90 days, so don't use them in production. Add the snapshot repository:

Gradle:

```kotlin
repositories {
    mavenCentral()
    maven("https://central.sonatype.com/repository/maven-snapshots/") {
        content { includeGroup("in.codefarm.optic") }
        mavenContent { snapshotsOnly() }
    }
}

dependencies {
    implementation("in.codefarm.optic:optic-spring-boot-starter:0.2.0-SNAPSHOT")
}
```

Maven, with the version `0.2.0-SNAPSHOT` for the starter:

```xml
<repositories>
  <repository>
    <id>central-portal-snapshots</id>
    <url>https://central.sonatype.com/repository/maven-snapshots/</url>
    <releases><enabled>false</enabled></releases>
    <snapshots><enabled>true</enabled></snapshots>
  </repository>
</repositories>
```

Builds cache a snapshot for a day. To get a newer one sooner, run Gradle with `--refresh-dependencies` or Maven with `-U`.

## Try the demo

The sample shop app has orders, products, payments (with 5% simulated gateway timeouts) and a built-in load generator:

```bash
./gradlew :optic-sample-app:bootRun --args='--spring.profiles.active=demo'
curl 'http://localhost:8080/demo/load?rps=20&errorRate=0.05'   # runs for 10 minutes; /demo/load/stop to stop
open http://localhost:8080/optic
```

## Several services, one dashboard (0.2.0, not released yet)

Let one service run Optic and point the others to it:

```yaml
spring.application.name: payments
optic.url: http://localhost:8080/optic
```

A service with `optic.url` has no dashboard of its own. You get one place for the metrics, logs and traces of all of
them, and a request that crosses services is **one** diagram. If the dashboard is down, the other services keep working.

Try it with the sample app, one command per terminal. Then open <http://localhost:8080/optic/services>:

```bash
./gradlew :optic-sample-app:bootRun --args='--spring.profiles.active=orders,demo'
./gradlew :optic-sample-app:bootRun --args='--spring.profiles.active=payments'
./gradlew :optic-sample-app:bootRun --args='--spring.profiles.active=ledger'
curl 'http://localhost:8080/demo/load?rps=20'
```

Containers and other machines need a token. Details and limits:
[One Optic for several services](docs/CONFIGURATION.md#one-optic-for-several-services).

## Request path (0.2.0, not released yet)

Open a trace to see every Spring component the request went through, with timings and the step that failed:

```
http post /api/orders
└─ OrderController.place
   └─ OrderService.place
      ├─ ProductCatalog.find
      └─ PaymentClient.charge
         └─ http post → payments.example.com   (network call)
```

- **On by default, no annotations needed.** It covers `@Controller`, `@Service`, `@Repository`, `@Component` and Spring
  Data repositories in your application's packages. Switch it off with `optic.traces.components.enabled=false`.
- **Standard trace IDs.** Optic uses the W3C `traceparent` ID that Spring Boot already creates and passes on, so it matches your
  logs and other tracing tools. `optic.traces.response-header=X-Trace-Id` also returns it to callers.
- **Not visible:** calls that skip the Spring proxy (`this.method()`, private methods, objects created with `new`),
  database calls, and HTTP clients not built from Boot's `RestClient.Builder`.

Details: [Request path](docs/CONFIGURATION.md#request-path-component-spans).

## Business metrics

Three ways to declare them. All end up as regular Micrometer meters tagged `optic.business=true`, so Prometheus
or OTLP see them too if you export those.

**Configuration**, no code changes:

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

**Annotations** (Micrometer):

```java
@Counted(value = "catalog.views", extraTags = {"optic.business", "true"})
public List<Product> all() { ... }
```

**Code**, through the `OpticMetrics` bean:

```java
opticMetrics.counter("signups.completed", "plan", plan).increment();
opticMetrics.timer("report.render").record(() -> render(report));
opticMetrics.gauge("cart.open", carts, Carts::openCount);
```

## Before production

- **Sampling.** Optic sets `management.tracing.sampling.probability=1.0` (every request is traced) unless you set it. Lower it, e.g. to `0.1`.
- **Access.** Keep `optic.ui.access` at `LOCALHOST` or use `ROLE` with Spring Security. Never `ANY` on a public network.
- **Memory.** Everything is bounded: typically 15–25 MB, about 65 MB with every cap full, and up to 130 MB if every trace crosses 100 components. See the [memory budget](docs/CONFIGURATION.md#memory-budget).
- **Privacy.** Optic never stores request bodies, headers, cookies or query strings. Sensitive span attributes (`password`, `token`, `authorization`, …) are masked.
- **Data lives in memory** and is gone after a restart. Storing it in a database is planned.

All settings: [docs/CONFIGURATION.md](docs/CONFIGURATION.md).

## How it works

```
 your app ──► collectors ──► bounded buffer ──► flusher (every 2s) ──► in-memory stores ──► query layer ──► /optic UI
             HTTP observations, OpenTelemetry spans,        aggregates 10s buckets,       percentiles from
             Logback events, business meters                 never blocks requests          merged histograms
```

More detail, with diagrams: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

Measuring a request costs one timestamp and one non-blocking queue offer, plus about 1 µs for each component call that
is recorded. If a buffer or store is full, Optic drops
and counts the data (`optic.buffer.dropped`, `optic.store.*.dropped`) instead of slowing your application down.

## Building from source

```bash
./gradlew build                        # compile, format check, all tests (incl. security suite)
./gradlew spotlessApply                # format
./gradlew :optic-sample-app:bootRun    # sample app on http://localhost:8080
./gradlew publishToMavenLocal          # install the current snapshot into ~/.m2 to try unreleased changes
```

| Module | Purpose |
|---|---|
| `optic-core` | Domain model, store SPI, in-memory stores, collectors, query services, `OpticMetrics` API |
| `optic-ui` | Controllers, Thymeleaf templates, vendored assets (HTMX, uPlot, fonts) |
| `optic-spring-boot` | Auto-configuration and `optic.*` properties |
| `optic-spring-boot-starter` | The one dependency applications add |
| `optic-sample-app` | Demo shop with load generator |

### Publishing a snapshot

On GitHub open **Actions → Snapshot → Run workflow** and choose a branch. The workflow runs the full build and publishes
the version in `gradle.properties`, which must end in `-SNAPSHOT`. Publishing again replaces the previous snapshot.

One-time setup: at <https://central.sonatype.com/publishing/namespaces>, open the menu next to the namespace and choose
**Enable SNAPSHOTs**.

### Releasing

Push a version tag (`git tag v0.2.0 && git push origin v0.2.0`). The Release workflow builds, signs and uploads to
Maven Central; then press **Publish** at <https://central.sonatype.com/publishing/deployments>. Releases are
permanent, so check the deployment first. Record the release in [CHANGELOG.md](CHANGELOG.md).

Architecture: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) · Design: [OPTIC_V1_LLD.md](OPTIC_V1_LLD.md) · Deviations and decisions: [docs/DECISIONS.md](docs/DECISIONS.md) ·
Conventions: [.claude/CLAUDE.md](.claude/CLAUDE.md)

---

Licensed under the [Apache License 2.0](LICENSE). Built by [codefarm.in](https://codefarm.in)
