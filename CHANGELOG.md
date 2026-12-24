# Changelog

All notable changes to Codefarm Optic. Versions follow [Semantic Versioning](https://semver.org);
before 1.0, minor versions may change the `optic.*` properties.

## [Unreleased]

- One Optic for several services: a service with `optic.url` sends its data to another service's Optic and runs no
  dashboard. The receiving one gets a Services page, a service selector, and service names on every page. Data from
  other machines or containers needs `optic.token`; `optic.ingest.enabled=false` refuses all of it.
- Service map: a page that shows which services call each other, counted from the recorded requests, with calls per
  minute, times, errors and example traces. `optic.metrics.max-connections` limits the connections.
- The menu can be reduced to icons, and Overview comes first in it.
- A request that crosses services is one trace and one Flow diagram, also when the clocks of the machines differ.
- Flow always fits the width of the page. Services open and close, one by one or all at once, and services, the calls
  between them and classes can all be selected for details.
- The Instances page also lists instances that stopped reporting.
- `optic.traces.max-spans-per-trace` now applies to each service in a trace.
- Applications that replace Optic beans: `TraceSummary`, `InstanceFilter`, `InstanceInfo` and `SignalFlusher` changed, and
  there is a new `ConnectionStore`.
- Traces show the request path: one span for each call into a `@Controller`, `@Service`, `@Repository`, `@Component`
  or Spring Data repository of the application. On by default; switch it off with
  `optic.traces.components.enabled=false`. A configured OTLP exporter receives these spans too.
- The trace page has three views: Flow (an animated diagram of the path), Steps (nested calls with own time) and the
  waterfall. Network calls stand out from internal ones, repeated calls are grouped, and the first line says what
  failed or took the time.
- Traces can be opened by ID from the Traces page, and `optic.traces.response-header` returns the ID to callers.
- The Config page lists components that are not recorded, with the reason.
- `@Async` calls appear under the component that started them when `spring.task.execution.propagate-context=true`.
- Traces that reach `optic.traces.max-spans-per-trace` keep their HTTP root span, name and route.
- `optic.buffer.span-capacity` now defaults to `40000` (was `10000`), so bursts drop fewer spans.

## [0.1.0] - 2026-12-05

First public release on Maven Central (`in.codefarm.optic:optic-spring-boot-starter`).

- Embedded `/optic` UI: overview, endpoints, traces, logs, business metrics, instances and config pages.
- HTTP RED metrics for Spring MVC with p50/p95/p99 from merged histograms.
- Traces from OpenTelemetry spans with waterfall view, attribute redaction and per-trace log lines.
- Logback log capture with live tail and trace correlation.
- Business metrics from YAML rules, Micrometer annotations or the `OpticMetrics` bean.
- Bounded in-memory stores; collectors drop and count instead of blocking requests.
- UI access modes `LOCALHOST` (default), `ROLE` (Spring Security), `ANY` and `DISABLED`.
- Requires Java 21+ and Spring Boot 4.2.

[Unreleased]: https://github.com/codefarm0/codefarm-optic/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/codefarm0/codefarm-optic/releases/tag/v0.1.0
