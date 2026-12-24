package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_B;
import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.POST_ORDERS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.latencies;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import in.codefarm.optic.histogram.Percentiles;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.store.memory.InMemoryInstanceRegistry;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OverviewQueryTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(600));
    private final InMemoryMetricStore store =
            new InMemoryMetricStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 100);
    private final InMemoryInstanceRegistry registry = new InMemoryInstanceRegistry(clock, Duration.ofHours(1));
    private final OverviewQuery query = new OverviewQuery(store, registry);
    private final TimeRange range = TimeRange.ending(clock.instant(), RangePreset.M15);

    @Test
    void aggregatesAcrossBucketsAndInstancesWithExactPercentiles() {
        store.writeHttp(List.of(
                bucket(INSTANCE_A, T0, 3, 0, 1, 10, 20, 30),
                bucket(INSTANCE_A, T0.plusSeconds(10), 1, 0, 0, 400),
                bucket(INSTANCE_B, T0, 2, 1, 1, 500, 600)));

        OverviewView view = query.overview(range, InstanceScope.all());

        assertThat(view.totals().requests()).isEqualTo(6);
        assertThat(view.totals().serverErrors()).isEqualTo(2);
        assertThat(view.totals().clientErrors()).isEqualTo(1);
        assertThat(view.totals().errorRate()).isCloseTo(2 / 6.0, within(1e-9));
        assertThat(view.totals().p95()).isEqualTo(Percentiles.value(latencies(10, 20, 30, 400, 500, 600), 0.95));
        assertThat(view.totals().perSecond()).isCloseTo(6 / (15 * 60.0), within(1e-9));
    }

    @Test
    void instanceFilterRestrictsTotals() {
        store.writeHttp(List.of(bucket(INSTANCE_A, T0, 3, 0, 0, 10, 10, 10), bucket(INSTANCE_B, T0, 2, 0, 0, 10, 10)));

        OverviewView view = query.overview(range, new InstanceScope(null, INSTANCE_B.key()));

        assertThat(view.totals().requests()).isEqualTo(2);
    }

    @Test
    void rebucketsTenSecondBucketsIntoRangeSteps() {
        // M15 uses 30s steps: three 10s buckets fall into the same step.
        store.writeHttp(List.of(
                bucket(INSTANCE_A, T0, 30, 0, 0, 10),
                bucket(INSTANCE_A, T0.plusSeconds(10), 30, 0, 0, 10),
                bucket(INSTANCE_A, T0.plusSeconds(20), 30, 0, 0, 10)));

        SeriesSet series = query.overview(range, InstanceScope.all()).series();

        int step = range.stepIndexOf(T0);
        assertThat(series.values(HttpSeries.THROUGHPUT).get(step)).isEqualTo(90 / 30.0);
        assertThat(series.values(HttpSeries.P95).get(step)).isNotNull();
        assertThat(series.values(HttpSeries.P95).get(step + 1)).isNull();
        assertThat(series.values(HttpSeries.THROUGHPUT).get(step + 1)).isZero();
        assertThat(series.timestamps()).hasSize(range.stepCount());
    }

    @Test
    void ranksSlowestAndFailingEndpoints() {
        store.writeHttp(List.of(
                bucket(INSTANCE_A, GET_ORDERS, T0, 2, 0, 0, 5, 5),
                bucket(INSTANCE_A, POST_ORDERS, T0, 2, 0, 2, 900, 900)));

        OverviewView view = query.overview(range, InstanceScope.all());

        assertThat(view.slowest()).extracting(EndpointRow::endpoint).containsExactly(POST_ORDERS, GET_ORDERS);
        assertThat(view.failing()).extracting(EndpointRow::endpoint).containsExactly(POST_ORDERS);
        assertThat(view.endpointCount()).isEqualTo(2);
    }

    @Test
    void countsActiveInstances() {
        registry.heartbeat(new InstanceInfo(INSTANCE_A, null, clock.instant()));
        registry.heartbeat(new InstanceInfo(INSTANCE_B, null, clock.instant().minusSeconds(3600)));

        assertThat(query.overview(range, InstanceScope.all()).instanceCount()).isEqualTo(1);
    }

    @Test
    void emptyStoreGivesZeroTotals() {
        OverviewView view = query.overview(range, InstanceScope.all());

        assertThat(view.hasTraffic()).isFalse();
        assertThat(view.totals().p99()).isEqualTo(Duration.ZERO);
        assertThat(view.slowest()).isEmpty();
    }

    static HttpBucket bucket(
            in.codefarm.optic.model.InstanceId instance,
            java.time.Instant start,
            long count,
            long clientErrors,
            long serverErrors,
            long... millis) {
        return bucket(instance, GET_ORDERS, start, count, clientErrors, serverErrors, millis);
    }

    static HttpBucket bucket(
            in.codefarm.optic.model.InstanceId instance,
            in.codefarm.optic.model.EndpointKey endpoint,
            java.time.Instant start,
            long count,
            long clientErrors,
            long serverErrors,
            long... millis) {
        return new HttpBucket(
                instance, endpoint, start, count, clientErrors, serverErrors, Map.of(), latencies(millis));
    }

    @Test
    void sameRouteInTwoServicesGivesTwoRows() {
        store.writeHttp(List.of(
                bucket(INSTANCE_A, GET_ORDERS, T0, 2, 0, 0, 10, 10),
                bucket(INSTANCE_B, GET_ORDERS, T0, 1, 0, 0, 10),
                bucket(PAYMENTS, GET_ORDERS, T0, 1, 0, 1, 10)));

        OverviewView view = query.overview(range, InstanceScope.all());

        assertThat(view.busiest())
                .extracting(EndpointRow::service, EndpointRow::requests)
                .containsExactly(tuple("shop", 3L), tuple("payments", 1L));
        assertThat(view.failing()).extracting(EndpointRow::service).containsExactly("payments");
        assertThat(view.isHot(view.busiest().getLast())).isTrue();
    }

    @Test
    void serviceFilterRestrictsTotals() {
        store.writeHttp(List.of(
                bucket(INSTANCE_A, GET_ORDERS, T0, 2, 0, 0, 10, 10), bucket(PAYMENTS, GET_ORDERS, T0, 1, 0, 0, 10)));

        assertThat(query.overview(range, InstanceScope.ofService("payments"))
                        .totals()
                        .requests())
                .isEqualTo(1);
    }
}
