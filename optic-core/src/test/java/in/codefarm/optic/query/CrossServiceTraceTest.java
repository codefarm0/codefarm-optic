package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** One request through orders, payments and ledger, whose clocks may disagree (LLD §20.7). */
class CrossServiceTraceTest {

    private static final InstanceId ORDERS = new InstanceId("orders", "host-1", 8080, T0);
    private static final InstanceId PAYMENTS = new InstanceId("payments", "host-2", 8080, T0);
    private static final InstanceId LEDGER = new InstanceId("ledger", "host-3", 8080, T0);

    private final InMemoryTraceStore store =
            new InMemoryTraceStore(new MutableClock(T0), InMemoryTraceStore.Limits.defaults());
    private final TraceQuery query = new TraceQuery(store, new InMemoryLogStore(10));

    @ParameterizedTest
    @ValueSource(longs = {0, 5_000, -5_000})
    void placesEveryServiceInsideTheCallThatReachedIt(long skewMillis) {
        // Payments' clock is wrong; its call to ledger is measured with the wrong clock too, ledger's own is right.
        store.write(List.of(
                span(LEDGER, "c1", "b2", SpanKind.SERVER, 45, 10),
                span(PAYMENTS, "b2", "b1", SpanKind.CLIENT, 40 + skewMillis, 20),
                span(PAYMENTS, "b1", "a2", SpanKind.SERVER, 30 + skewMillis, 40)));
        store.write(List.of(
                span(ORDERS, "a2", "a1", SpanKind.CLIENT, 20, 60), span(ORDERS, "a1", null, SpanKind.SERVER, 0, 100)));

        TraceView view = query.detail("t1").orElseThrow();

        assertThat(view.summary().rootName()).isEqualTo("a1");
        assertThat(view.summary().duration()).isEqualTo(Duration.ofMillis(100));
        assertThat(view.summary().services()).containsExactlyInAnyOrder("orders", "payments", "ledger");
        assertThat(view.spans()).extracting(WaterfallSpan::spanId).containsExactly("a1", "a2", "b1", "b2", "c1");
        assertThat(view.spans())
                .extracting(span -> Duration.between(T0, span.start()).toMillis())
                .containsExactly(0L, 20L, 30L, 40L, 45L);
        assertThat(view.path().waiting()).isEqualTo(Duration.ofMillis(60));
        assertThat(view.path().flow(TracePaths.wide(false)).boxes())
                .extracting(FlowDiagram.Box::name)
                .containsExactly("orders", "payments", "ledger");
        assertThat(view.isArriving(T0.plusMillis(200))).isFalse();
    }

    @Test
    void keepsAServiceThatWorksOnAfterItsCallerGaveUp() {
        store.write(List.of(
                span(ORDERS, "a1", null, SpanKind.SERVER, 0, 100),
                span(ORDERS, "a2", "a1", SpanKind.CLIENT, 10, 50),
                span(PAYMENTS, "b1", "a2", SpanKind.SERVER, 12, 900)));

        TraceView view = query.detail("t1").orElseThrow();

        assertThat(view.spans().getLast().start()).isEqualTo(T0.plusMillis(12));
        assertThat(view.summary().duration()).isEqualTo(Duration.ofMillis(100));
    }

    @Test
    void saysThatSpansAreStillArrivingForTenSeconds() {
        store.write(List.of(span(PAYMENTS, "b1", "a2", SpanKind.SERVER, 0, 40)));

        TraceView view = query.detail("t1").orElseThrow();

        assertThat(view.isArriving(T0.plusSeconds(2))).isTrue();
        assertThat(view.isArriving(T0.plusSeconds(11))).isFalse();
    }

    private static SpanRecord span(
            InstanceId instance, String id, @Nullable String parent, SpanKind kind, long at, long millis) {
        Instant start = T0.plusMillis(at);
        return new SpanRecord(
                "t1",
                id,
                parent,
                id,
                kind,
                instance,
                start,
                Duration.ofMillis(millis),
                SpanStatus.OK,
                null,
                null,
                Map.of());
    }
}
