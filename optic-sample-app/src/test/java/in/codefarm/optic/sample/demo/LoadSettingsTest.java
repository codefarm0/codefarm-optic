package in.codefarm.optic.sample.demo;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class LoadSettingsTest {

    @Test
    void acceptsReasonableSettings() {
        assertThatNoException().isThrownBy(() -> new LoadSettings(20, 0.05, Duration.ofMinutes(10)));
    }

    @Test
    void rejectsRunawayLoad() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LoadSettings(10_000, 0.05, Duration.ofMinutes(1)));
        assertThatIllegalArgumentException().isThrownBy(() -> new LoadSettings(20, 1.5, Duration.ofMinutes(1)));
        assertThatIllegalArgumentException().isThrownBy(() -> new LoadSettings(20, 0.05, Duration.ofDays(1)));
    }
}
