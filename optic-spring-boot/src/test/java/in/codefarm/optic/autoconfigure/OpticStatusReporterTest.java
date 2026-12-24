package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.remote.RemoteSink;
import in.codefarm.optic.query.ConfigEntry;
import in.codefarm.optic.query.ConfigReport;
import in.codefarm.optic.query.FeatureStatus;
import in.codefarm.optic.query.SkippedComponent;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.stereotype.Service;

class OpticStatusReporterTest {

    private static final AutoConfigurations ALL = AutoConfigurations.of(
            OpticCoreAutoConfiguration.class,
            OpticHttpAutoConfiguration.class,
            OpticTracingAutoConfiguration.class,
            OpticComponentAutoConfiguration.class,
            OpticLoggingAutoConfiguration.class,
            OpticBusinessAutoConfiguration.class,
            OpticIngestAutoConfiguration.class,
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
    void senderNamesItsReceiverAndReportsNoUiOrStore() {
        new WebApplicationContextRunner()
                .withConfiguration(ALL)
                .withPropertyValues("optic.url=http://localhost:8080/optic")
                .run(context -> {
                    OpticStatusReporter reporter = context.getBean(OpticStatusReporter.class);
                    assertThat(byName(reporter.report())).doesNotContainKeys("ui", "store", "ingest");
                    assertThat(reporter.banner(reporter.features()))
                            .isEqualTo("Optic sends data to http://localhost:8080/optic (no local dashboard)");
                    assertThat(context)
                            .doesNotHaveBean("opticOverviewController")
                            .doesNotHaveBean("opticIngestController");
                });
    }

    @Test
    void senderWorksWithoutThymeleafAndOnWebFlux() {
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(ALL)
                .withPropertyValues("optic.url=http://localhost:8080/optic")
                .withClassLoader(new FilteredClassLoader("org.thymeleaf"))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(RemoteSink.class));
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
    void componentsAreCountedAndSkippedOnesListedWithTheReason() {
        new WebApplicationContextRunner()
                .withConfiguration(ALL)
                .withConfiguration(AutoConfigurations.of(AopAutoConfiguration.class))
                .withPropertyValues(
                        "optic.traces.components.packages=in.codefarm.optic.autoconfigure",
                        // Its controller is in the traced package only here.
                        "optic.ingest.enabled=false")
                .withUserConfiguration(Traced.class, FinalService.class)
                .run(context -> {
                    ConfigReport report =
                            context.getBean(OpticStatusReporter.class).report();
                    assertThat(byName(report).get("components").detail()).startsWith("1 traced, ");
                    assertThat(report.skippedComponents())
                            .contains(new SkippedComponent(FinalService.class.getName(), "final class"));
                });
    }

    @Test
    void componentsAreOffWhenSwitchedOffOrWithoutTraces() {
        var runner = new WebApplicationContextRunner().withConfiguration(ALL);
        runner.withPropertyValues("optic.traces.components.enabled=false")
                .run(context -> assertThat(byName(context.getBean(OpticStatusReporter.class)
                                        .report())
                                .get("components")
                                .detail())
                        .isEqualTo("optic.traces.components.enabled=false"));
        runner.withPropertyValues("optic.traces.enabled=false").run(context -> {
            ConfigReport report = context.getBean(OpticStatusReporter.class).report();
            assertThat(byName(report).get("components").active()).isFalse();
            assertThat(report.skippedComponents()).isEmpty();
        });
    }

    @Test
    void traceIdHeaderFilterIsRegisteredOnlyWhenAHeaderIsNamed() {
        var runner = new WebApplicationContextRunner().withConfiguration(ALL);
        runner.run(context -> assertThat(context).doesNotHaveBean("opticTraceIdHeaderFilter"));
        runner.withPropertyValues("optic.traces.response-header=")
                .run(context -> assertThat(context.getBean("opticTraceIdHeaderFilter", FilterRegistrationBean.class)
                                .isEnabled())
                        .isFalse());
        runner.withPropertyValues("optic.traces.response-header=X Trace: Id")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("optic.traces.response-header must contain only"));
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

    @Service
    static class Traced {}

    @Service
    static final class FinalService {}
}
