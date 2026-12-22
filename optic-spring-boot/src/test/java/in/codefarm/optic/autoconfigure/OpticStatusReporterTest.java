package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.query.ConfigEntry;
import in.codefarm.optic.query.ConfigReport;
import in.codefarm.optic.query.FeatureStatus;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class OpticStatusReporterTest {

    private static final AutoConfigurations ALL = AutoConfigurations.of(
            OpticCoreAutoConfiguration.class,
            OpticHttpAutoConfiguration.class,
            OpticTracingAutoConfiguration.class,
            OpticLoggingAutoConfiguration.class,
            OpticBusinessAutoConfiguration.class,
            OpticUiAutoConfiguration.class);

    @Test
    void servletAppHasEveryFeatureAndBannerWithUiPath() {
        new WebApplicationContextRunner().withConfiguration(ALL).run(context -> {
            OpticStatusReporter reporter = context.getBean(OpticStatusReporter.class);
            Map<String, FeatureStatus> features = byName(reporter.report());
            assertThat(features.values()).allMatch(FeatureStatus::active);
            assertThat(reporter.report().properties())
                    .contains(new ConfigEntry("optic.traces.components.packages", "application packages"));
            assertThat(reporter.banner(reporter.features()))
                    .startsWith("Optic ready at http://localhost:-1/optic (http metrics, traces, logs, business;")
                    .endsWith("store=memory)");
        });
    }

    @Test
    void reactiveAppExplainsWhyHttpAndUiAreOff() {
        new ReactiveWebApplicationContextRunner().withConfiguration(ALL).run(context -> {
            Map<String, FeatureStatus> features =
                    byName(context.getBean(OpticStatusReporter.class).report());
            assertThat(features.get("http metrics").detail()).isEqualTo("WebFlux is not supported in v1");
            assertThat(features.get("ui").active()).isFalse();
            assertThat(features.get("traces").active()).isTrue();
        });
    }

    @Test
    void withoutLogbackLogsAreOffWithReason() {
        new ApplicationContextRunner()
                .withConfiguration(ALL)
                .withClassLoader(new FilteredClassLoader("ch.qos.logback"))
                .run(context -> assertThat(byName(context.getBean(OpticStatusReporter.class)
                                        .report())
                                .get("logs")
                                .detail())
                        .contains("Log4j2 is not supported"));
    }

    @Test
    void propertySwitchesAreReported() {
        new WebApplicationContextRunner()
                .withConfiguration(ALL)
                .withPropertyValues("optic.traces.enabled=false", "optic.ui.access=DISABLED")
                .run(context -> {
                    OpticStatusReporter reporter = context.getBean(OpticStatusReporter.class);
                    Map<String, FeatureStatus> features = byName(reporter.report());
                    assertThat(features.get("traces").detail()).isEqualTo("optic.traces.enabled=false");
                    assertThat(features.get("ui").detail()).isEqualTo("optic.ui.access=DISABLED");
                    assertThat(reporter.banner(reporter.features())).startsWith("Optic ready, UI off");
                    assertThat(reporter.report().properties())
                            .anySatisfy(entry -> assertThat(entry.key()).isEqualTo("optic.ui.access"));
                });
    }

    @Test
    void formatsDurationsLikeYaml() {
        assertThat(OpticStatusReporter.format(java.time.Duration.ofSeconds(10))).isEqualTo("10s");
        assertThat(OpticStatusReporter.format(java.time.Duration.ofHours(1))).isEqualTo("1h");
        assertThat(OpticStatusReporter.format(java.time.Duration.ofMinutes(5))).isEqualTo("5m");
        assertThat(OpticStatusReporter.format(java.time.Duration.ofMillis(1500)))
                .isEqualTo("1500ms");
    }

    private static Map<String, FeatureStatus> byName(ConfigReport report) {
        return report.features().stream().collect(Collectors.toMap(FeatureStatus::name, Function.identity()));
    }
}
