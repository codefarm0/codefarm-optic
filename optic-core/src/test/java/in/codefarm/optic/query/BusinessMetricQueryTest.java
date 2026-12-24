package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_B;
import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.latencies;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BusinessMetricQueryTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(60));
    private final InMemoryMetricStore store =
            new InMemoryMetricStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 100);
    private final BusinessMetricQuery query = new BusinessMetricQuery(store);
    private final TimeRange range = TimeRange.ending(clock.instant(), RangePreset.M5);

    @Test
    void summarisesCountersWithTagBreakdown() {
        store.writeBusiness(List.of(
                sample(INSTANCE_A, "orders.placed", BusinessMetricType.COUNTER, Map.of("channel", "web"), T0, 6),
                sample(INSTANCE_B, "orders.placed", BusinessMetricType.COUNTER, Map.of("channel", "app"), T0, 2)));

        BusinessCard card = query.list(range, InstanceScope.all()).getFirst();

        assertThat(card.value()).isEqualTo(8);
        assertThat(card.perMinute()).isCloseTo(8 / 5.0, within(1e-9));
        assertThat(card.breakdown()).extracting(TagShare::value).containsExactly("web", "app");
        assertThat(card.breakdown().getFirst().share()).isCloseTo(0.75, within(1e-9));
    }

    @Test
    void ignoresTechnicalAnnotationTagsInBreakdown() {
        store.writeBusiness(List.of(sample(
                INSTANCE_A,
                "catalog.views",
                BusinessMetricType.COUNTER,
                Map.of("class", "com.shop.Catalog", "method", "all", "result", "success"),
                T0,
                4)));

        assertThat(query.list(range, InstanceScope.all()).getFirst().breakdown())
                .isEmpty();
    }

    @Test
    void gaugeShowsLatestValuePerSeriesSummedAcrossInstances() {
        store.writeBusiness(List.of(
                sample(INSTANCE_A, "cart.open", BusinessMetricType.GAUGE, Map.of(), T0, 3),
                sample(INSTANCE_A, "cart.open", BusinessMetricType.GAUGE, Map.of(), T0.plusSeconds(10), 5),
                sample(INSTANCE_B, "cart.open", BusinessMetricType.GAUGE, Map.of(), T0, 4)));

        assertThat(query.list(range, InstanceScope.all()).getFirst().value()).isEqualTo(9);
    }

    @Test
    void timerCardHasCallsAndPercentile() {
        store.writeBusiness(List.of(new BusinessSample(
                INSTANCE_A, "payment.duration", BusinessMetricType.TIMER, Map.of(), T0, 3, latencies(100, 200, 900))));

        BusinessCard card = query.list(range, InstanceScope.all()).getFirst();

        assertThat(card.value()).isEqualTo(3);
        assertThat(card.p95()).isNotNull().isGreaterThan(Duration.ofMillis(500));
        assertThat(query.series("payment.duration", range, InstanceScope.all()).values("value"))
                .filteredOn(value -> value != null)
                .hasSize(1);
    }

    private static BusinessSample sample(
            in.codefarm.optic.model.InstanceId instance,
            String name,
            BusinessMetricType type,
            Map<String, String> tags,
            java.time.Instant start,
            double value) {
        return new BusinessSample(instance, name, type, tags, start, value, null);
    }

    @Test
    void sameMetricInTwoServicesGivesTwoCards() {
        store.writeBusiness(List.of(
                sample(PAYMENTS, "orders.placed", BusinessMetricType.COUNTER, Map.of(), T0, 1),
                sample(INSTANCE_A, "orders.placed", BusinessMetricType.COUNTER, Map.of(), T0, 6)));

        assertThat(query.list(range, InstanceScope.all()))
                .extracting(BusinessCard::service, BusinessCard::value)
                .containsExactly(tuple("payments", 1.0), tuple("shop", 6.0));
        assertThat(query.list(range, InstanceScope.ofService("shop"))).hasSize(1);
    }
}
