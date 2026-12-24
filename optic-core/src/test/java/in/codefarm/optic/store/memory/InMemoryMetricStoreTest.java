package in.codefarm.optic.store.memory;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_B;
import static in.codefarm.optic.testing.Fixtures.POST_ORDERS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.bucket;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.store.spi.BusinessQuery;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InMemoryMetricStoreTest {

    private static final Duration RESOLUTION = Duration.ofSeconds(10);
    private static final Duration RETENTION = Duration.ofMinutes(1); // 6 slots

    private final MutableClock clock = new MutableClock(T0);
    private final InMemoryMetricStore store = new InMemoryMetricStore(clock, RESOLUTION, RETENTION, 3);

    @Test
    void mergesBucketsWithSameStart() {
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0, 2, 10, 20)));
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0, 1, 30)));

        List<HttpBucket> result = store.queryHttp(allBetween(T0, T0.plusSeconds(10)));

        assertThat(result).singleElement().satisfies(merged -> {
            assertThat(merged.count()).isEqualTo(3);
            assertThat(merged.latency().totalCount()).isEqualTo(3);
        });
    }

    @Test
    void overwritesSlotWhenRingWrapsAround() {
        clock.set(T0.plusSeconds(60));
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0, 1, 10)));
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0.plusSeconds(60), 5, 10)));

        List<HttpBucket> result = store.queryHttp(allBetween(T0.minusSeconds(60), T0.plusSeconds(120)));

        assertThat(result).singleElement().extracting(HttpBucket::bucketStart).isEqualTo(T0.plusSeconds(60));
    }

    @Test
    void ignoresLateWriteOfOlderBucketIntoNewerSlot() {
        clock.set(T0.plusSeconds(60));
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0.plusSeconds(60), 5, 10)));
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0, 1, 10)));

        assertThat(store.queryHttp(allBetween(T0, T0.plusSeconds(120))))
                .singleElement()
                .extracting(HttpBucket::count)
                .isEqualTo(5L);
    }

    @Test
    void hidesBucketsOlderThanRetention() {
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0, 1, 10)));
        clock.advance(Duration.ofMinutes(2));

        assertThat(store.queryHttp(allBetween(T0.minusSeconds(3600), clock.instant())))
                .isEmpty();
    }

    @Test
    void dropsNewSeriesBeyondCap() {
        store.writeHttp(List.of(
                bucket(INSTANCE_A, GET_ORDERS, T0, 1, 10),
                bucket(INSTANCE_A, POST_ORDERS, T0, 1, 10),
                bucket(INSTANCE_B, GET_ORDERS, T0, 1, 10),
                bucket(INSTANCE_B, POST_ORDERS, T0, 1, 10)));

        assertThat(store.seriesCount()).isEqualTo(3);
        assertThat(store.droppedSeries()).isEqualTo(1);
        assertThat(store.queryHttp(allBetween(T0, T0.plusSeconds(10)))).hasSize(3);
    }

    @Test
    void filtersByInstanceAndEndpoint() {
        store.writeHttp(List.of(
                bucket(INSTANCE_A, GET_ORDERS, T0, 1, 10),
                bucket(INSTANCE_A, POST_ORDERS, T0, 2, 10),
                bucket(INSTANCE_B, GET_ORDERS, T0, 4, 10)));

        var query = new HttpQuery(new InstanceFilter(null, INSTANCE_A.key()), T0, T0.plusSeconds(10), GET_ORDERS);

        assertThat(store.queryHttp(query))
                .singleElement()
                .extracting(HttpBucket::count)
                .isEqualTo(1L);
    }

    @Test
    void mergesBusinessCountersAndKeepsLatestGauge() {
        store.writeBusiness(List.of(sample("orders.placed", BusinessMetricType.COUNTER, 2)));
        store.writeBusiness(List.of(sample("orders.placed", BusinessMetricType.COUNTER, 3)));
        store.writeBusiness(List.of(sample("cart.size", BusinessMetricType.GAUGE, 7)));
        store.writeBusiness(List.of(sample("cart.size", BusinessMetricType.GAUGE, 4)));

        var counters =
                store.queryBusiness(new BusinessQuery(InstanceFilter.all(), T0, T0.plusSeconds(10), "orders.placed"));
        var gauges = store.queryBusiness(new BusinessQuery(InstanceFilter.all(), T0, T0.plusSeconds(10), "cart.size"));

        assertThat(counters).singleElement().extracting(BusinessSample::value).isEqualTo(5.0);
        assertThat(gauges).singleElement().extracting(BusinessSample::value).isEqualTo(4.0);
    }

    private static BusinessSample sample(String name, BusinessMetricType type, double value) {
        return new BusinessSample(INSTANCE_A, name, type, Map.of("channel", "web"), T0, value, null);
    }

    private static HttpQuery allBetween(Instant from, Instant to) {
        return new HttpQuery(InstanceFilter.all(), from, to, null);
    }

    @Test
    void mergesBucketsOfAnInstanceThatRestartedWithinOneBucket() {
        var restarted =
                new InstanceId(INSTANCE_A.application(), INSTANCE_A.host(), INSTANCE_A.port(), T0.plusSeconds(3));
        store.writeHttp(List.of(bucket(INSTANCE_A, GET_ORDERS, T0, 2, 10, 20)));
        store.writeHttp(List.of(bucket(restarted, GET_ORDERS, T0, 1, 30)));

        assertThat(store.queryHttp(allBetween(T0, T0.plusSeconds(10))))
                .singleElement()
                .satisfies(merged -> {
                    assertThat(merged.count()).isEqualTo(3);
                    assertThat(merged.instance()).isEqualTo(restarted);
                });
    }
}
