package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.spi.BusinessQuery;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OpticCoreAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    MetricsAutoConfiguration.class,
                    SimpleMetricsExportAutoConfiguration.class,
                    OpticCoreAutoConfiguration.class));

    @Test
    void registersStoresBufferAndFlusherByDefault() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(MetricStore.class);
            assertThat(context).hasSingleBean(TraceStore.class);
            assertThat(context).hasSingleBean(SignalBuffer.class);
            assertThat(context).hasSingleBean(SignalFlusher.class);
            assertThat(context.getBean(MetricStore.class)).isInstanceOf(InMemoryMetricStore.class);
            assertThat(context.getBean(SignalFlusher.class).isRunning()).isTrue();
        });
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues("optic.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(SignalFlusher.class);
            assertThat(context).doesNotHaveBean(OpticProperties.class);
        });
    }

    @Test
    void usesUserProvidedStore() {
        runner.withBean("customStore", MetricStore.class, NoOpMetricStore::new).run(context -> {
            assertThat(context).hasSingleBean(MetricStore.class);
            assertThat(context.getBean(MetricStore.class)).isInstanceOf(NoOpMetricStore.class);
        });
    }

    @Test
    void registersSelfMetricsWithInternalTag() {
        runner.run(context -> {
            MeterRegistry registry = context.getBean(MeterRegistry.class);
            assertThat(registry.find("optic.buffer.dropped")
                            .tag("signal", "http")
                            .tag("optic.internal", "true")
                            .functionCounter())
                    .isNotNull();
            assertThat(registry.find("optic.flush.duration").timer()).isNotNull();
            assertThat(registry.find("optic.store.series.dropped").functionCounter())
                    .isNotNull();
        });
    }

    @Test
    void namesInstanceAfterApplication() {
        runner.withPropertyValues("spring.application.name=shop")
                .run(context -> assertThat(context.getBean(InstanceIdentity.class)
                                .current()
                                .application())
                        .isEqualTo("shop"));
    }

    @Test
    void bindsPropertyDefaults() {
        runner.run(context -> {
            OpticProperties properties = context.getBean(OpticProperties.class);
            assertThat(properties.metrics().maxSeries()).isEqualTo(500);
            assertThat(properties.ui().path()).isEqualTo("/optic");
            assertThat(properties.ui().access()).isEqualTo(OpticProperties.UiAccess.LOCALHOST);
            assertThat(properties.business().metrics()).isEmpty();
        });
    }

    @Test
    void failsStartupOnInvalidProperty() {
        runner.withPropertyValues("optic.metrics.resolution=10s", "optic.metrics.retention=5s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("optic.metrics.retention"));
    }

    @Test
    void failsStartupOnInvalidUiPath() {
        runner.withPropertyValues("optic.ui.path=optic")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("optic.ui.path"));
    }

    static final class NoOpMetricStore implements MetricStore {
        @Override
        public void writeHttp(List<HttpBucket> buckets) {}

        @Override
        public void writeBusiness(List<BusinessSample> samples) {}

        @Override
        public List<HttpBucket> queryHttp(HttpQuery query) {
            return List.of();
        }

        @Override
        public List<BusinessSample> queryBusiness(BusinessQuery query) {
            return List.of();
        }
    }
}
