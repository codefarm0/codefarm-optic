package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.collect.remote.RemoteSink;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.query.OverviewQuery;
import in.codefarm.optic.store.memory.InMemoryConnectionStore;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.spi.BusinessQuery;
import in.codefarm.optic.store.spi.ConnectionStore;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.InstanceRegistry;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
            assertThat(context).hasSingleBean(ConnectionStore.class);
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
    void usesUserProvidedConnectionStore() {
        var own = new InMemoryConnectionStore(Clock.systemUTC(), Duration.ofSeconds(10), Duration.ofHours(1), 1);
        runner.withBean("customStore", ConnectionStore.class, () -> own)
                .run(context ->
                        assertThat(context.getBean(ConnectionStore.class)).isSameAs(own));
    }

    @Test
    void failsStartupWithoutRoomForConnections() {
        runner.withPropertyValues("optic.metrics.max-connections=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("optic.metrics.max-connections"));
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
            assertThat(registry.find("optic.store.connections.dropped").functionCounter())
                    .isNotNull();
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

    @Test
    void senderHasNoStoresQueriesOrIngest() {
        runner.withPropertyValues("optic.url=http://localhost:1/optic").run(context -> {
            assertThat(context).hasSingleBean(SignalFlusher.class).hasSingleBean(RemoteSink.class);
            assertThat(context)
                    .doesNotHaveBean(MetricStore.class)
                    .doesNotHaveBean(TraceStore.class)
                    .doesNotHaveBean(ConnectionStore.class)
                    .doesNotHaveBean(LogStore.class)
                    .doesNotHaveBean(InstanceRegistry.class)
                    .doesNotHaveBean(OverviewQuery.class);
            assertThat(context.getBean(MeterRegistry.class)
                            .find("optic.remote.sent")
                            .tag("optic.internal", "true")
                            .functionCounter())
                    .isNotNull();
        });
    }

    @Test
    void emptyUrlMeansNoUrl() {
        runner.withPropertyValues("optic.url=", "optic.token=").run(context -> {
            assertThat(context).hasSingleBean(MetricStore.class).doesNotHaveBean(RemoteSink.class);
            assertThat(context.getBean(OpticProperties.class).token()).isNull();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost:8080/optic", "/optic", "ftp://localhost/optic", "http:///optic"})
    void failsStartupOnInvalidReceiverAddress(String url) {
        runner.withPropertyValues("optic.url=" + url)
                .run(context ->
                        assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("optic.url"));
    }

    @Test
    void failsStartupOnInvalidTokenWithoutRepeatingIt() {
        runner.withPropertyValues("optic.token=top secret")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("optic.token")
                        .hasMessageNotContaining("top secret"));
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
