# CLAUDE.md — Codefarm Optic

Embedded observability starter for Spring Boot ("Trace it. Fix it. Ship it.").
**`OPTIC_V1_LLD.md` is the single source of truth** for scope, design and milestones. Read the relevant section before touching a module. This file covers *how* we write code.

---

## 1. Ground rules

1. Build milestones in the order of LLD §15. Each one must compile, pass `./gradlew build` and leave `optic-sample-app` runnable before moving on.
2. When the spec and reality conflict (wrong Boot 4.x class name, API missing, hook behaves differently): stop, record it in `docs/DECISIONS.md`, pick the closest equivalent, continue.
3. Where the spec is silent, choose the simplest option that keeps v2 extension points (shared stores, standalone server, multi-instance) intact, and leave a `// DECISION:` comment.
4. Verify every Spring Boot 4.2 artifact, auto-configuration class and property against the Boot 4.2 reference docs (or the jar's `spring-configuration-metadata.json`). Never guess from Boot 3 memory.
5. Don't add scope. No features, frameworks or abstractions beyond the LLD.

## 2. Stack

- Java 21 (`--release 21`), Spring Boot 4.2.x (Spring Framework 7.1, JUnit 6), Gradle 9 (Kotlin DSL) with wrapper, version catalog `gradle/libs.versions.toml`, conventions in `build-logic/`:
  - `optic.java-conventions` — every module: Boot BOM platform, JSpecify, `-parameters -Werror`, test deps, Spotless Java.
  - `optic.java-library` — publishable modules: `java-library`, sources jar, doclint, `maven-publish`.
  - `optic.root-conventions` — root: Spotless for `*.gradle.kts` (ktlint) and misc files.
  - Only `optic-sample-app` applies the Spring Boot plugin.
- UI: Thymeleaf + HTMX 2.x + uPlot 1.6.x, all vendored (no CDNs).
- Tests: JUnit Jupiter 6, AssertJ, Spring Boot test, `ApplicationContextRunner`, MockMvc, ArchUnit.
- **Not allowed:** Lombok, reflection tricks, custom annotation processors, Guava/Commons-style utility libs, extra frameworks.

## 3. Commands

```bash
./gradlew build                       # compile + tests + securityTest suite + spotlessCheck (CI entry point)
./gradlew spotlessApply               # format before committing
./gradlew :optic-core:test            # one module
./gradlew :optic-core:test --tests 'in.codefarm.optic.histogram.*'
./gradlew :optic-spring-boot:securityTest   # UI access modes with Spring Security on the classpath
./gradlew :optic-sample-app:bootRun   # then open http://localhost:8080/optic
./gradlew :optic-sample-app:bootRun --args='--spring.profiles.active=demo'   # + /demo/load?rps=20&errorRate=0.05
# Three services, one Optic: run the sample with the profiles orders,demo / payments / ledger, one terminal each
./gradlew publishToMavenLocal         # try the starter in another app
git tag vX.Y.Z && git push origin vX.Y.Z   # release: CI uploads to Maven Central, then press Publish in the portal; update CHANGELOG.md first
```

- Tests that need Spring Security go in `optic-spring-boot/src/securityTest`, never in `src/test`.
- Sample-app tests share one cached Spring context: assert "at least", never exact totals.
- After changing `OpticProperties`, regenerate the property table in `docs/CONFIGURATION.md` from
  `optic-spring-boot/build/classes/java/main/META-INF/spring-configuration-metadata.json`.

Run `./gradlew build` before declaring any task done. Never report tests as passing without running them.

## 4. Architecture rules (enforced by ArchUnit — don't fight them)

- `optic-core`: no Spring Web, no Thymeleaf, no Boot autoconfigure.
- `optic-ui` talks **only** to `in.codefarm.optic.query..`.
- In core: `collect` and `query` never depend on each other; both may use `store.spi` and `model`. `store.memory` depends only on `store.spi` and `model`.
- Collectors write **only** to `SignalBuffer`; only the flusher writes to stores; only query services read stores.
- Nothing depends on `optic-sample-app`.
- Optional deps (Logback, AOP, Security, `optic-ui` in `optic-spring-boot`) are `compileOnly` + `testImplementation`, never `api`.

## 5. Clean code — Java

### Design
- **Small, single-purpose classes and methods.** A method does one thing at one level of abstraction. If you need "and" to describe it, split it.
- **Prefer immutability.** Domain types are `record`s, validated in compact constructors. Defensive-copy collections (`List.copyOf`, `Map.copyOf`).
- **Model closed sets with types:** `enum` and `sealed` interfaces + exhaustive `switch` with pattern matching. No stringly-typed state.
- **Composition over inheritance.** Inherit only from framework types that require it (e.g. `AppenderBase`).
- **Program to the SPI interface,** not the in-memory implementation.
- **No static mutable state.** No singletons outside Spring.
- `final` classes by default unless designed for extension; fields `private final` wherever possible.
- Keep visibility minimal: package-private by default, `public` only for SPI, API, auto-config and records shared across packages.

### Naming
- Intention-revealing names; no abbreviations except well-known ones (`id`, `http`, `url`, `p95`).
- Classes are nouns (`TraceStore`, `SignalFlusher`), methods are verbs (`writeHttp`, `findTrace`), booleans read as predicates (`isRoot`, `errorsOnly`).
- Units in names when ambiguous: `durationNanos`, `sumMicros`, `epochMillis`. Prefer `Duration`/`Instant` over raw longs at API boundaries.
- No `Manager`, `Helper`, `Util`, `Impl` suffixes. Implementations are named by what makes them different (`InMemoryTraceStore`).

### Null-safety
- Every package has `package-info.java` with JSpecify `@NullMarked`.
- Mark nullable fields/params/returns with `@Nullable`. Return `Optional` for "may not exist" lookups; never `Optional` as a field or parameter.
- Never return `null` collections — return empty.

### Errors and logging
- Fail fast at startup on invalid configuration, with a message naming the property/rule.
- At runtime, **observability must never break the host app**: collectors, interceptors and stores catch, count (`optic.*` self-metric) and drop. Never propagate into a business call.
- Don't swallow exceptions silently — count them and log at WARN, rate-limited.
- Use specific exception types; no `catch (Exception)` except at well-defined boundaries (flusher loop, interceptor), and comment why.
- Never log from inside the Logback appender. Optic's own library loggers (`in.codefarm.optic.{api,autoconfigure,collect,…}`) are excluded from capture; application code is captured even under `in.codefarm.optic` (D-018).

### Comments and docs
- Code should read without comments. Comment the **why** (trade-offs, spec references like `// LLD §7.2`), never the what.
- Javadoc on every public type in SPI and API packages (`store.spi`, `api`), including contract notes for v2 store authors.
- No commented-out code, no TODOs without context.

## 6. Spring Boot best practices

### Dependency injection
- **Constructor injection only.** No field or setter injection; no `@Autowired` (single constructor is enough).
- Inject the narrowest type you need (an interface, not the implementation; a query service, not a store).
- Optional or lazily-needed collaborators: `ObjectProvider<T>` (`getIfAvailable`, `orderedStream`), never `@Autowired(required = false)` or `ApplicationContext.getBean`.
- No circular dependencies. If you need one, the design is wrong — split the class.

### Auto-configuration (library code — Optic is a starter)
- Module layout follows the Spring Boot reference "Creating Your Own Starter": `optic-spring-boot` holds the auto-configuration (Boot's `acme-spring-boot` naming), `optic-spring-boot-starter` is an empty jar with only required (never optional) dependencies. No module name starts with `spring-boot`.
- One `@AutoConfiguration` class per feature (LLD §4.2), registered in `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
- **No `@ComponentScan`, no `@Component`/`@Service`/`@Repository` stereotypes in library modules.** Every bean is declared explicitly with `@Bean` in an auto-configuration, so users see and control what Optic adds.
- Nested `@Configuration(proxyBeanMethods = false)` classes for grouped conditional beans; never call one `@Bean` method from another — take the dependency as a method parameter.
- Every user-replaceable bean is `@ConditionalOnMissingBean`. Use `@ConditionalOnClass(name = "...")` (string form) for optional dependencies that may be absent at runtime.
- Order explicitly with `@AutoConfiguration(before = …, after = …)` against Boot's real classes — verify names for Boot 4.2.
- Properties toggles use `@ConditionalOnBooleanProperty` with `matchIfMissing = true` for features on by default.
- Lifecycle-managed components (flusher, heartbeat) implement `SmartLifecycle` or use `@Bean(destroyMethod = …)`; no `@PostConstruct` doing I/O or starting threads.
- Name threads (`optic-flusher`) and make them daemon; never use the common `ForkJoinPool` for Optic work.
- Every auto-configuration has an `ApplicationContextRunner` test.

### Configuration properties
- One root type: record-based `OpticProperties` with nested records per area, `@ConfigurationProperties("optic")` + `@Validated`.
- Defaults live on the record via `@DefaultValue`, so the generated metadata shows them. Use `Duration`, `DataSize`, enums — not raw strings/longs.
- Document every property with an `@param` tag on the record (field Javadoc for classes); it becomes the IDE description via `spring-boot-configuration-processor`. Wording rules (Spring Boot reference):
  - plain text only, no HTML or `{@code}`; one short sentence, ending with a period;
  - don't start with "The" or "A";
  - booleans start with "Whether" or "Enable";
  - collections start with "Comma-separated list";
  - use `Duration` (state the unit only if it isn't milliseconds) and `DataSize`, not raw `long`s;
  - don't repeat the default value in the description unless it is computed at runtime.
- After changing properties, review the generated `META-INF/spring-configuration-metadata.json`.
- **No `@Value`.** No reading `Environment` directly except in `OpticEnvironmentPostProcessor`.
- Kebab-case in YAML (`max-spans-per-trace`); every new property is documented in `docs/CONFIGURATION.md`.

### Web (optic-ui and sample app)
- Controllers are thin: parse request → call one query/service → return view or DTO. No business logic, no store access.
- Use `@GetMapping`/`@PostMapping` etc.; bind query params to records where there are more than two.
- Return records as DTOs; never expose domain internals or entities directly.
- Errors in the sample app use `ProblemDetail` (RFC 9457) via `@RestControllerAdvice`; Optic UI errors render an Optic error fragment, never the host's error page.
- HTTP clients: `RestClient` (sync). No `RestTemplate`.
- Validation at the edge with Jakarta Bean Validation (`@Valid`) on request DTOs.

### Observability conventions (we are the observability library — set the example)
- Meter names: dot-separated lowercase (`optic.buffer.dropped`), tags lowercase with bounded values. Optic internal meters carry `optic.internal=true`; business meters `optic.business=true`.
- Never put unbounded values (ids, URIs, user input) into meter tags.
- Prefer the `Observation` API over hand-rolled timers when instrumenting.

### Logging
- SLF4J `private static final Logger log = LoggerFactory.getLogger(X.class);` — parameterized messages `log.info("Optic ready at {}", url)`, never string concatenation.
- Levels: ERROR = Optic feature broken; WARN = degraded (drops, store failures, rate-limited); INFO = startup summary and skipped features only; DEBUG = everything else. Optic must be quiet at INFO after startup.
- Never log sensitive data.

### Sample app
- Standard Boot layout: `@SpringBootApplication` at the root package, feature packages beneath (`order`, `payment`, `product`, `cart`, `demo`), each holding its controller, service and records.
- Config in `application.yml`; demo-only settings in `application-demo.yml`.
- Virtual threads enabled (`spring.threads.virtual.enabled=true`) for the load generator.

## 7. Formatting

All formatting is automated — never hand-format, never argue with the formatter.

- **Java:** Spotless + Palantir Java Format (4-space indent, 120 col; it also removes unused imports), `forbidWildcardImports()`, `trimTrailingWhitespace()`, `endWithNewline()`.
- **Imports:** no wildcards; ordering is owned by Palantir Java Format (static first, then ASCII) — see DECISIONS D-004.
- **Gradle Kotlin DSL (`*.gradle.kts`):** Spotless `kotlinGradle { ktlint() }`.
- **Misc (`*.md`, `*.yml`, `*.html`, `*.css`, `*.js`, `.gitignore`):** Spotless `format("misc")` with trailing whitespace trim + final newline; 2-space indent for YAML/HTML/CSS/JS.
- **`.editorconfig`** at the root mirrors these rules (UTF-8, LF, final newline, 4 spaces for Java/Kotlin, 2 for YAML/HTML/CSS/JS/JSON) so IDEs agree with Spotless.
- `./gradlew build` fails on unformatted code (`check` depends on `spotlessCheck`). Run `./gradlew spotlessApply` before finishing a task.

### Code layout within a class
1. `static final` constants
2. instance fields (`private final` first)
3. constructors
4. public methods (in order of importance / call flow)
5. package-private / private helpers, placed after their first caller
6. nested types last

Records: compact constructor for validation first, then static factories, then methods.

## 8. Performance rules (request path is sacred)

- Request path cost: one `nanoTime()`, one record allocation, one `offer()`. Target < 2 µs p99.
- **Never** on the request path: blocking I/O, locks held across I/O, `synchronized` (outside the flusher's aggregator), unbounded collections, regex compilation, string formatting for logs.
- Every collection that grows with traffic is **bounded** and has a property controlling its cap. When full: drop + count, never block.
- Precompile regexes and SpEL expressions once; cache them.
- Never store computed percentiles — merge histograms, compute at query time.
- Route labels use path patterns, never raw URIs (cardinality).

## 9. Security and privacy

- Never capture request bodies, headers, cookies or query strings beyond what the host app already logs.
- Redact span attributes matching `optic.redact.attribute-patterns`.
- UI default access is `LOCALHOST`. Don't weaken defaults; the sample app opens it only in the `demo` profile.
- No secrets, credentials or real user data in code, tests or fixtures.

## 10. Testing

- Write tests alongside the code in the same milestone — not after.
- Test names describe behaviour: `dropsSignalWhenBufferIsFull()`, `mergesBucketsWithSameStart()`.
- Structure: given / when / then, one behaviour per test. AssertJ for assertions.
- Unit tests for pure logic (histogram, stores, mappers, aggregation) need no Spring context.
- Auto-config: `ApplicationContextRunner` covering property on/off, missing classes, WebFlux, Log4j2, and `@ConditionalOnMissingBean` override.
- UI: MockMvc — every route renders 200 with empty and with fixture data.
- Inject a `Clock` (or time source) anywhere time matters; no `Thread.sleep` in unit tests. End-to-end tests may wait on flushes with a bounded poll.
- No mocking of types we own when a real in-memory implementation is cheap.

## 11. UI (optic-ui)

- Templates live under `templates/optic/`; static assets under `optic-static/`, served at `{ui.path}/assets/**`.
- Controllers: thin, one per page, constructor-injected query services, return `optic/...` view names, relative mappings (path prefix applied by auto-config).
- No business logic in templates or controllers — view records come ready from the query layer.
- No inline scripts beyond the tiny bootstrap (CSP-friendly). All assets local.
- Follow the visual design in LLD §10.3 and `docs/ui/Codefarm Optic UX.html`: real `<button>`/`<a>`, visible focus, 44px targets, 4.5:1 contrast, honour `prefers-reduced-motion`.

## 12. Housekeeping

- Keep dependency versions in `gradle/libs.versions.toml`; never hard-code versions in module build files.
- Commits: small, one logical change, imperative subject (`Add in-memory trace store eviction`). Don't commit unless asked.
- Update `docs/DECISIONS.md` for every deviation from the LLD, and `docs/CONFIGURATION.md` when adding a property.
