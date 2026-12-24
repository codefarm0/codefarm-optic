package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_B;
import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.bucket;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.store.memory.InMemoryInstanceRegistry;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class ServiceQueryTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(120));
    private final InMemoryMetricStore metrics =
            new InMemoryMetricStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 100);
    private final InMemoryInstanceRegistry registry = new InMemoryInstanceRegistry(clock, Duration.ofHours(1));

    @Test
    void listsEveryServiceWithItsOwnNumbers() {
        registry.heartbeat(new InstanceInfo(INSTANCE_A, null, clock.instant()));
        registry.heartbeat(new InstanceInfo(INSTANCE_B, null, clock.instant()));
        registry.heartbeat(new InstanceInfo(PAYMENTS, null, T0));
        metrics.writeHttp(
                List.of(bucket(INSTANCE_A, GET_ORDERS, T0, 2, 10, 10), bucket(INSTANCE_B, GET_ORDERS, T0, 1, 10)));

        List<ServiceRow> rows =
                new ServiceQuery(metrics, registry, clock).list(TimeRange.ending(clock.instant(), RangePreset.M5));

        assertThat(rows).extracting(ServiceRow::name).containsExactly("payments", "shop");
        ServiceRow payments = rows.getFirst();
        assertThat(payments.isActive()).isFalse();
        assertThat(payments.silence()).isEqualTo(Duration.ofSeconds(120));
        assertThat(payments.requests()).isZero();
        assertThat(rows.getLast().activeInstances()).isEqualTo(2);
        assertThat(rows.getLast().requests()).isEqualTo(3);
    }
}
