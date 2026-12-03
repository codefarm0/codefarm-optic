package in.codefarm.optic.store.memory;

import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.INSTANCE_B;
import static in.codefarm.optic.testing.Fixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class InMemoryInstanceRegistryTest {

    @Test
    void listsOnlyInstancesWithRecentHeartbeat() {
        var clock = new MutableClock(T0);
        var registry = new InMemoryInstanceRegistry(clock);
        registry.heartbeat(new InstanceInfo(INSTANCE_A, "1.0", T0.minusSeconds(120)));
        registry.heartbeat(new InstanceInfo(INSTANCE_B, null, T0.minusSeconds(5)));

        assertThat(registry.activeInstances(Duration.ofSeconds(30)))
                .extracting(InstanceInfo::id)
                .containsExactly(INSTANCE_B);
    }
}
