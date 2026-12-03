package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

class OpticEnvironmentPostProcessorTest {

    private final OpticEnvironmentPostProcessor processor = new OpticEnvironmentPostProcessor();

    @Test
    void addsTracingAndAnnotationDefaults() {
        var environment = new MockEnvironment();

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("management.tracing.sampling.probability"))
                .isEqualTo("1.0");
        assertThat(environment.getProperty("management.observations.annotations.enabled"))
                .isEqualTo("true");
    }

    @Test
    void userSettingsWin() {
        var environment = new MockEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource("user", Map.of("management.tracing.sampling.probability", "0.1")));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("management.tracing.sampling.probability"))
                .isEqualTo("0.1");
    }

    @Test
    void switchesOtlpExportOffWhenNoEndpointIsConfigured() {
        var environment = new MockEnvironment();

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("management.otlp.metrics.export.enabled"))
                .isEqualTo("false");
        assertThat(environment.getProperty("management.otlp.tracing.export.enabled"))
                .isEqualTo("false");
        assertThat(environment.getProperty("management.otlp.logging.export.enabled"))
                .isEqualTo("false");
    }

    @Test
    void keepsOtlpExportWhenAnEndpointIsConfigured() {
        var environment = new MockEnvironment().withProperty("OTEL_EXPORTER_OTLP_ENDPOINT", "http://collector:4318");

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("management.otlp.metrics.export.enabled"))
                .isNull();
    }

    @Test
    void explicitOtlpSettingWins() {
        var environment = new MockEnvironment().withProperty("management.otlp.metrics.export.enabled", "true");

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("management.otlp.metrics.export.enabled"))
                .isEqualTo("true");
    }

    @Test
    void doesNothingWhenOpticIsDisabled() {
        var environment = new MockEnvironment().withProperty("optic.enabled", "false");

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("management.tracing.sampling.probability"))
                .isNull();
    }
}
