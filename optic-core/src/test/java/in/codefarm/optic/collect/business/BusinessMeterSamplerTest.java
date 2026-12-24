package in.codefarm.optic.collect.business;

import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.api.MicrometerOpticMetrics;
import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.spi.BusinessQuery;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.testing.MutableClock;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class BusinessMeterSamplerTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(1));
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final InMemoryMetricStore store =
            new InMemoryMetricStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 100);
    private final BusinessTimings timings = new BusinessTimings();
    private final BusinessMeterSampler sampler =
            new BusinessMeterSampler(() -> registry, timings, Duration.ofSeconds(10));
    private final MicrometerOpticMetrics metrics = new MicrometerOpticMetrics(() -> registry);

    @Test
    void writesCounterDeltasPerFlush() {
        Counter counter = metrics.counter("orders.placed", "channel", "web");
        counter.increment(3);
        store.writeBusiness(sampler.sample(clock.instant(), INSTANCE_A));
        counter.increment(2);
        store.writeBusiness(sampler.sample(clock.instant().plusSeconds(2), INSTANCE_A));
        store.writeBusiness(sampler.sample(clock.instant().plusSeconds(4), INSTANCE_A));

        BusinessSample sample = single("orders.placed");
        assertThat(sample.value()).isEqualTo(5);
        assertThat(sample.type()).isEqualTo(BusinessMetricType.COUNTER);
        assertThat(sample.tags()).containsEntry("channel", "web").doesNotContainKey("optic.business");
    }

    @Test
    void writesLatestGaugeValue() {
        var open = new AtomicInteger(4);
        metrics.gauge("cart.open", open, AtomicInteger::get);
        store.writeBusiness(sampler.sample(clock.instant(), INSTANCE_A));
        open.set(9);
        store.writeBusiness(sampler.sample(clock.instant(), INSTANCE_A));

        assertThat(single("cart.open").value()).isEqualTo(9);
    }

    @Test
    void usesExactHistogramForOpticRecordedTimers() {
        Timer timer = metrics.timer("payment.duration");
        record(timer, 20);
        record(timer, 800);
        store.writeBusiness(sampler.sample(clock.instant(), INSTANCE_A));

        BusinessSample sample = single("payment.duration");
        assertThat(sample.value()).isEqualTo(2);
        assertThat(sample.timing().totalCount()).isEqualTo(2);
        assertThat(sample.timing().maxMicros()).isEqualTo(800_000);
    }

    @Test
    void fallsBackToMeanForOtherTimers() {
        Timer timer = metrics.timer("search.duration");
        timer.record(Duration.ofMillis(100));
        timer.record(Duration.ofMillis(300));
        store.writeBusiness(sampler.sample(clock.instant(), INSTANCE_A));

        BusinessSample sample = single("search.duration");
        assertThat(sample.timing().totalCount()).isEqualTo(2);
        assertThat(sample.timing().mean()).isEqualTo(Duration.ofMillis(200));
    }

    @Test
    void ignoresMetersWithoutBusinessTag() {
        registry.counter("http.client.requests").increment();
        store.writeBusiness(sampler.sample(clock.instant(), INSTANCE_A));

        assertThat(store.queryBusiness(all())).isEmpty();
    }

    private void record(Timer timer, long millis) {
        timer.record(Duration.ofMillis(millis));
        timings.record(timer.getId(), Duration.ofMillis(millis).toNanos());
    }

    private BusinessSample single(String name) {
        List<BusinessSample> samples = store.queryBusiness(
                new BusinessQuery(InstanceFilter.all(), T0.minusSeconds(60), T0.plusSeconds(60), name));
        assertThat(samples).hasSize(1);
        return samples.getFirst();
    }

    private static BusinessQuery all() {
        return new BusinessQuery(InstanceFilter.all(), T0.minusSeconds(60), T0.plusSeconds(60), null);
    }
}
