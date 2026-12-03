package in.codefarm.optic.store.memory;

import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.span;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.TraceSearch;
import in.codefarm.optic.store.spi.TraceSummary;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.util.List;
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
}
