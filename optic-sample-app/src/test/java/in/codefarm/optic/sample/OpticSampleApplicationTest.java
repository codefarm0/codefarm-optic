package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.instance.InstanceIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpticSampleApplicationTest {

    @Autowired
    SignalFlusher flusher;

    @Autowired
    InstanceIdentity identity;

    @Autowired
    MeterRegistry registry;

    @Test
    void opticStartsWithTheApplication() {
        assertThat(flusher.isRunning()).isTrue();
        assertThat(identity.current().application()).isEqualTo("optic-sample");
        assertThat(identity.current().port()).isPositive();
        assertThat(registry.find("optic.buffer.dropped")
                        .tag("optic.internal", "true")
                        .functionCounters())
                .hasSize(3);
    }
}
