package in.codefarm.optic.store.memory;

import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.from;
import static in.codefarm.optic.testing.Fixtures.span;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.TraceSearch;
import in.codefarm.optic.store.spi.TraceSummary;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class InMemoryTraceStoreTest {

    private final MutableClock clock = new MutableClock(T0);

    @Test
    void assemblesTraceFromSpansArrivingInSeveralWrites() {
        var store = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());

        store.write(List.of(span("t1", "child", "root", T0.plusMillis(10), 50)));
        store.write(List.of(span("t1", "root", null, T0, 100)));

        TraceSummary summary = store.findTrace("t1").orElseThrow().summary();
        assertThat(summary.rootName()).isEqualTo("span-root");
        assertThat(summary.route()).isEqualTo("/api/orders/{id}");
        assertThat(summary.spanCount()).isEqualTo(2);
        assertThat(summary.duration()).isEqualTo(Duration.ofMillis(100));
        assertThat(store.findTrace("t1").orElseThrow().spans())
                .extracting(SpanRecord::spanId)
                .containsExactly("root", "child");
    }

    @Test
    void treatsSpanWithMissingParentAsRoot() {
        var store = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());

        store.write(List.of(span("t1", "a", "remote-parent", T0, 30)));

        assertThat(store.findTrace("t1").orElseThrow().summary().rootName()).isEqualTo("span-a");
    }

    @Test
    void evictionKeepsErrorAndSlowestTraces() {
        var limits = new InMemoryTraceStore.Limits(3, 200, 1, 1, Duration.ofHours(1));
        var store = new InMemoryTraceStore(clock, limits);

        store.write(List.of(span("error", "s", null, T0, 10, SpanStatus.ERROR)));
        store.write(List.of(span("slow", "s", null, T0.plusMillis(1), 5_000)));
        for (int i = 0; i < 10; i++) {
            store.write(List.of(span("fast-" + i, "s", null, T0.plusMillis(10 + i), 1)));
        }

        assertThat(store.findTrace("error")).isPresent();
        assertThat(store.findTrace("slow")).isPresent();
        assertThat(store.findTrace("fast-0")).isEmpty();
        assertThat(store.findTrace("fast-9")).isPresent();
        assertThat(store.traceCount()).isEqualTo(5);
    }

    @Test
    void reservoirTracesExpireAfterRetention() {
        var limits = new InMemoryTraceStore.Limits(1, 200, 5, 5, Duration.ofMinutes(10));
        var store = new InMemoryTraceStore(clock, limits);
        store.write(List.of(span("error", "s", null, T0, 10, SpanStatus.ERROR)));

        clock.advance(Duration.ofMinutes(11));
        store.write(List.of(span("new", "s", null, clock.instant(), 1)));

        assertThat(store.findTrace("error")).isEmpty();
    }

    @Test
    void capsSpansPerTrace() {
        var limits = new InMemoryTraceStore.Limits(10, 2, 0, 0, Duration.ofHours(1));
        var store = new InMemoryTraceStore(clock, limits);

        store.write(List.of(span("t1", "a", null, T0, 10), span("t1", "b", "a", T0, 5), span("t1", "c", "a", T0, 5)));

        assertThat(store.findTrace("t1").orElseThrow().spans()).hasSize(2);
        assertThat(store.droppedSpans()).isEqualTo(1);
    }

    @Test
    void keepsRootAndRouteWhenItArrivesAtTheSpanCap() {
        var store = new InMemoryTraceStore(clock, capOf(3));

        store.write(List.of(
                span("t1", "a", "root", T0.plusMillis(1), 1),
                span("t1", "b", "root", T0.plusMillis(2), 1),
                span("t1", "c", "root", T0.plusMillis(3), 1)));
        store.write(List.of(serverSpan("t1", "root", "remote-parent", T0)));

        var trace = store.findTrace("t1").orElseThrow();
        assertThat(trace.summary().rootName()).isEqualTo("span-root");
        assertThat(trace.summary().route()).isEqualTo("/api/orders/{id}");
        assertThat(trace.spans()).extracting(SpanRecord::spanId).containsExactly("root", "b", "c");
        assertThat(store.droppedSpans()).isEqualTo(1);
    }

    @Test
    void prefersReplacingSuccessfulSpansWhenRootArrivesAtTheCap() {
        var store = new InMemoryTraceStore(clock, capOf(2));

        store.write(List.of(
                span("t1", "failed", "root", T0.plusMillis(1), 1, SpanStatus.ERROR),
                span("t1", "ok", "root", T0.plusMillis(2), 1),
                serverSpan("t1", "root", null, T0)));

        assertThat(store.findTrace("t1").orElseThrow().spans())
                .extracting(SpanRecord::spanId)
                .containsExactly("root", "failed");
    }

    @Test
    void staysBoundedWhenOneTraceIdIsReusedForManyRequests() {
        var store = new InMemoryTraceStore(clock, capOf(3));

        for (int i = 0; i < 10; i++) {
            store.write(List.of(serverSpan("t1", "request-" + i, "remote-parent", T0.plusMillis(i))));
        }

        assertThat(store.findTrace("t1").orElseThrow().spans()).hasSize(3);
        assertThat(store.droppedSpans()).isEqualTo(7);
    }

    @Test
    void ignoresDuplicateRootAtTheCap() {
        var store = new InMemoryTraceStore(clock, capOf(2));
        var root = serverSpan("t1", "root", null, T0);

        store.write(List.of(span("t1", "a", "root", T0.plusMillis(1), 1), root, root));

        assertThat(store.findTrace("t1").orElseThrow().spans())
                .extracting(SpanRecord::spanId)
                .containsExactly("root", "a");
    }

    @Test
    void failedComponentSpanDoesNotFailTheTrace() {
        var store = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());

        store.write(List.of(failedComponentSpan("t1", "component", "root"), serverSpan("t1", "root", null, T0)));

        assertThat(store.findTrace("t1").orElseThrow().summary().isError()).isFalse();
    }

    @Test
    void failedComponentSpanArrivingBeforeItsRootDoesNotUseTheErrorReservoir() {
        var limits = new InMemoryTraceStore.Limits(1, 200, 5, 0, Duration.ofHours(1));
        var store = new InMemoryTraceStore(clock, limits);

        store.write(List.of(failedComponentSpan("t1", "component", "root")));
        store.write(List.of(serverSpan("t1", "root", null, T0)));
        store.write(List.of(serverSpan("t2", "root", null, T0.plusMillis(5))));

        assertThat(store.findTrace("t1")).isEmpty();
    }

    @Test
    void failedRootStillFailsTheTraceWithComponentSpans() {
        var store = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());

        store.write(List.of(
                failedComponentSpan("t1", "component", "root"), span("t1", "root", null, T0, 100, SpanStatus.ERROR)));

        assertThat(store.findTrace("t1").orElseThrow().summary().isError()).isTrue();
    }

    @Test
    void searchFiltersByDurationErrorsAndOrdersNewestFirst() {
        var store = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());
        store.write(List.of(
                span("old-slow", "s", null, T0, 900),
                span("new-slow-error", "s", null, T0.plusSeconds(5), 800, SpanStatus.ERROR),
                span("fast", "s", null, T0.plusSeconds(6), 5)));

        var slow =
                new TraceSearch(InstanceFilter.all(), T0, T0.plusSeconds(60), null, Duration.ofMillis(500), false, 10);
        var errors = new TraceSearch(InstanceFilter.all(), T0, T0.plusSeconds(60), null, null, true, 10);

        assertThat(store.findTraces(slow))
                .extracting(TraceSummary::traceId)
                .containsExactly("new-slow-error", "old-slow");
        assertThat(store.findTraces(errors)).extracting(TraceSummary::traceId).containsExactly("new-slow-error");
    }

    private static InMemoryTraceStore.Limits capOf(int maxSpansPerTrace) {
        return new InMemoryTraceStore.Limits(10, maxSpansPerTrace, 0, 0, Duration.ofHours(1));
    }

    private static SpanRecord serverSpan(String traceId, String spanId, @Nullable String parentSpanId, Instant start) {
        return copy(
                span(traceId, spanId, parentSpanId, start, 100),
                SpanKind.SERVER,
                Map.of("http.route", "/api/orders/{id}"));
    }

    private static SpanRecord failedComponentSpan(String traceId, String spanId, String parentSpanId) {
        return copy(
                span(traceId, spanId, parentSpanId, T0.plusMillis(1), 1, SpanStatus.ERROR),
                SpanKind.INTERNAL,
                Map.of(SpanRecord.COMPONENT_ATTRIBUTE, "service"));
    }

    private static SpanRecord copy(SpanRecord span, SpanKind kind, Map<String, String> attributes) {
        return new SpanRecord(
                span.traceId(),
                span.spanId(),
                span.parentSpanId(),
                span.name(),
                kind,
                span.instance(),
                span.start(),
                span.duration(),
                span.status(),
                span.errorType(),
                span.errorMessage(),
                attributes);
    }

    @Test
    void capsSpansPerServiceWithinATrace() {
        var store = new InMemoryTraceStore(clock, capOf(2));

        store.write(List.of(
                span("t1", "a", null, T0, 10),
                span("t1", "b", "a", T0, 5),
                span("t1", "c", "a", T0, 5),
                from(PAYMENTS, serverSpan("t1", "p", "b", T0))));

        assertThat(store.findTrace("t1").orElseThrow().spans())
                .extracting(SpanRecord::spanId)
                .containsExactlyInAnyOrder("a", "b", "p");
    }

    @Test
    void findsTracesByAnyServiceThatHandledARequest() {
        var store = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());
        var refund = copy(
                from(PAYMENTS, span("t1", "p", "a", T0.plusMillis(1), 5)),
                SpanKind.SERVER,
                Map.of("http.route", "/refunds"));
        store.write(List.of(span("t1", "a", null, T0, 10), refund, span("t2", "a", null, T0, 10)));

        assertThat(store.findTraces(search("payments", null)))
                .extracting(TraceSummary::traceId)
                .containsExactly("t1");
        assertThat(store.findTraces(search("payments", "/refunds"))).hasSize(1);
        assertThat(store.findTraces(search("shop", "/refunds"))).isEmpty();
        assertThat(store.findTraces(search("shop", null))).hasSize(2);
    }

    private static TraceSearch search(String application, @Nullable String route) {
        return new TraceSearch(new InstanceFilter(application, null), T0, T0.plusSeconds(60), route, null, false, 10);
    }
}
