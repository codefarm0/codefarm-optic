package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.POST_ORDERS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.latencies;
import static in.codefarm.optic.testing.Fixtures.span;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.Outcome;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EndpointQueryTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(60));
    private final InMemoryMetricStore metrics =
            new InMemoryMetricStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 100);
    private final InMemoryTraceStore traces = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());
    private final EndpointQuery query = new EndpointQuery(metrics, traces);
    private final TimeRange range = TimeRange.ending(clock.instant(), RangePreset.M15);

    @Test
    void listsEndpointsSortedByRequestedColumn() {
        metrics.writeHttp(List.of(
                new HttpBucket(INSTANCE_A, GET_ORDERS, T0, 10, 0, 0, Map.of(), latencies(5)),
                new HttpBucket(INSTANCE_A, POST_ORDERS, T0, 2, 0, 1, Map.of(), latencies(800))));

        assertThat(query.list(range, InstanceScope.all(), EndpointSort.REQUESTS))
                .extracting(EndpointRow::endpoint)
                .containsExactly(GET_ORDERS, POST_ORDERS);
        assertThat(query.list(range, InstanceScope.all(), EndpointSort.P95))
                .extracting(EndpointRow::endpoint)
                .containsExactly(POST_ORDERS, GET_ORDERS);
        assertThat(query.list(range, InstanceScope.all(), EndpointSort.ERROR_RATE))
                .first()
                .extracting(EndpointRow::endpoint)
                .isEqualTo(POST_ORDERS);
    }

    @Test
    void detailIncludesOutcomesExceptionsAndSlowestTraces() {
        metrics.writeHttp(List.of(new HttpBucket(
                INSTANCE_A,
                GET_ORDERS,
                T0,
                10,
                2,
                3,
                Map.of("TimeoutException", 2L, "IllegalStateException", 1L),
                latencies(5, 10, 900))));
        traces.write(List.of(
                span("fast", "s", null, T0, 5), span("slow", "s", null, T0.plusSeconds(1), 900, SpanStatus.ERROR)));

        EndpointDetailView detail = query.detail(GET_ORDERS, range, InstanceScope.all());

        assertThat(detail.summary().requests()).isEqualTo(10);
        assertThat(detail.outcomes())
                .extracting(OutcomeCount::outcome, OutcomeCount::count)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(Outcome.SUCCESS, 5L),
                        org.assertj.core.groups.Tuple.tuple(Outcome.CLIENT_ERROR, 2L),
                        org.assertj.core.groups.Tuple.tuple(Outcome.SERVER_ERROR, 3L));
        assertThat(detail.topExceptions()).first().isEqualTo(new ExceptionCount("TimeoutException", 2));
        assertThat(detail.slowestTraces()).extracting(TraceRef::traceId).containsExactly("slow", "fast");
        assertThat(detail.slowestTraces().getFirst().error()).isTrue();
    }
}
