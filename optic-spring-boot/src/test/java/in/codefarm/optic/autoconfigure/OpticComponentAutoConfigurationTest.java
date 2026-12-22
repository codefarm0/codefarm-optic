package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.component.ComponentEligibility;
import in.codefarm.optic.collect.component.ComponentSpanInterceptor;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

class OpticComponentAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    AopAutoConfiguration.class,
                    OpticCoreAutoConfiguration.class,
                    OpticComponentAutoConfiguration.class))
            .withUserConfiguration(Application.class);

    @Test
    void tracesComponentsOfTheApplicationPackagesByDefault() {
        runner.run(context -> {
            assertThat(AopUtils.isCglibProxy(context.getBean(Greeting.class))).isTrue();
            assertThat(tracedCalls(
                            context.getBean(Tracing.class),
                            () -> context.getBean(Greeting.class).greet()))
                    .containsExactly("Names.name", "Greeting.greet", "request");
        });
    }

    @Test
    void skipsUnsafeBeansWhichKeepWorking() {
        runner.withUserConfiguration(PrivateListener.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(AopUtils.isAopProxy(context.getBean(PrivateListener.class)))
                    .isFalse();
            context.publishEvent("hello");
            assertThat(context.getBean(PrivateListener.class).last()).isEqualTo("hello");
            assertThat(context.getBean(ComponentEligibility.class).skipped())
                    .containsKey(PrivateListener.class.getName());
        });
    }

    @Test
    void recordsScopedBeansOnce() {
        runner.withUserConfiguration(ScopedGreeting.class)
                .run(context -> assertThat(tracedCalls(
                                context.getBean(Tracing.class),
                                () -> context.getBean("scopedGreeting", ScopedGreeting.class)
                                        .greet()))
                        .containsExactly("ScopedGreeting.greet", "request"));
    }

    @Test
    void canBeSwitchedOff() {
        for (String property :
                List.of("optic.enabled=false", "optic.traces.enabled=false", "optic.traces.components.enabled=false")) {
            runner.withPropertyValues(property).run(context -> {
                assertThat(context).hasNotFailed().doesNotHaveBean(ComponentSpanInterceptor.class);
                assertThat(AopUtils.isAopProxy(context.getBean(Greeting.class))).isFalse();
            });
        }
    }

    @Test
    void backsOffWithoutMicrometerTracing() {
        new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(OpticCoreAutoConfiguration.class, OpticComponentAutoConfiguration.class))
                .withClassLoader(new FilteredClassLoader("io.micrometer.tracing"))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("opticComponentAdvisor"));
    }

    @Test
    void worksWithoutAspectJ() {
        // Public bean: the filtered class loader can't define proxies of package-private classes.
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AopAutoConfiguration.class,
                        OpticCoreAutoConfiguration.class,
                        OpticComponentAutoConfiguration.class))
                .withPropertyValues("optic.traces.components.packages=in.codefarm.optic.autoconfigure")
                .withClassLoader(new FilteredClassLoader("org.aspectj"))
                .withUserConfiguration(PublicService.class)
                .run(context -> assertThat(AopUtils.isAopProxy(context.getBean(PublicService.class)))
                        .isTrue());
    }

    @Test
    void configuredPackagesReplaceTheDefault() {
        runner.withPropertyValues("optic.traces.components.packages=com.shop,com.billing")
                .run(context -> assertThat(AopUtils.isAopProxy(context.getBean(Greeting.class)))
                        .isFalse());
    }

    @Test
    void tracesNothingWhenThereAreNoApplicationPackages() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AopAutoConfiguration.class,
                        OpticCoreAutoConfiguration.class,
                        OpticComponentAutoConfiguration.class))
                .withUserConfiguration(Names.class)
                .run(context -> assertThat(AopUtils.isAopProxy(context.getBean(Names.class)))
                        .isFalse());
    }

    @Test
    void beansInjectedByClassStillStartWithInterfaceProxies() {
        for (String property : List.of("spring.aop.proxy-target-class=false", "spring.aop.auto=false")) {
            runner.withPropertyValues(property)
                    .withUserConfiguration(WithInterface.class, NeedsClass.class)
                    .run(context -> assertThat(context).hasNotFailed());
        }
    }

    @Test
    void supportsCircularReferences() {
        runner.withAllowCircularReferences(true)
                .withUserConfiguration(CircleA.class, CircleB.class)
                .run(context -> assertThat(context.getBean(CircleA.class).go()).isEqualTo("ok"));
    }

    @Test
    void publishesDroppedCallsAsInternalMetric() {
        runner.withPropertyValues("optic.traces.components.max-per-trace=1").run(context -> {
            var registry = new SimpleMeterRegistry();
            context.getBean("opticComponentMetrics", MeterBinder.class).bindTo(registry);

            tracedCalls(
                    context.getBean(Tracing.class),
                    () -> context.getBean(Greeting.class).greet());

            assertThat(registry.get("optic.components.dropped")
                            .tag("optic.internal", "true")
                            .functionCounter()
                            .count())
                    .isEqualTo(1);
            assertThat(registry.get("optic.components.failures")
                            .functionCounter()
                            .count())
                    .isZero();
        });
    }

    @Test
    void componentLimitStaysBelowTheSpanLimit() {
        runner.withPropertyValues("optic.traces.max-spans-per-trace=50")
                .run(context -> assertThat(context.getBean(OpticProperties.class)
                                .traces()
                                .components()
                                .maxPerTrace())
                        .isEqualTo(49));
        runner.withPropertyValues("optic.traces.components.max-per-trace=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("optic.traces.components.max-per-trace must be positive"));
    }

    /** Names of the finished spans, callees first. */
    @SuppressWarnings("try")
    private static List<String> tracedCalls(Tracing tracing, Runnable work) {
        var request = tracing.provider().get("test").spanBuilder("request").startSpan();
        try (Scope scope = request.makeCurrent()) {
            work.run();
        } finally {
            request.end();
        }
        return tracing.exporter().getFinishedSpanItems().stream()
                .map(SpanData::getName)
                .toList();
    }

    record Tracing(SdkTracerProvider provider, InMemorySpanExporter exporter) implements AutoCloseable {
        @Override
        public void close() {
            provider.close();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @AutoConfigurationPackage
    @Import({Greeting.class, Names.class, TracerConfiguration.class})
    static class Application {

        @Bean
        Tracing tracing() {
            var exporter = InMemorySpanExporter.create();
            return new Tracing(
                    SdkTracerProvider.builder()
                            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                            .build(),
                    exporter);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TracerConfiguration {

        @Bean
        Tracer tracer(Tracing tracing) {
            return new OtelTracer(tracing.provider().get("test"), new OtelCurrentTraceContext(), event -> {});
        }
    }

    @Service
    static class Greeting {
        private final Names names;

        Greeting(Names names) {
            this.names = names;
        }

        String greet() {
            return "Hello " + names.name();
        }
    }

    @Service
    static class Names {
        String name() {
            return "Optic";
        }
    }

    @Service
    public static class PublicService {
        public String go() {
            return "ok";
        }
    }

    @Service
    static class PrivateListener {
        private String last = "";

        String last() {
            return last;
        }

        @EventListener
        private void on(String event) {
            last = event;
        }
    }

    @Service("scopedGreeting")
    @org.springframework.context.annotation.Scope(value = "prototype", proxyMode = ScopedProxyMode.TARGET_CLASS)
    static class ScopedGreeting {
        String greet() {
            return "hello";
        }
    }

    interface Contract {}

    @Service
    static class WithInterface implements Contract {}

    @Service
    static class NeedsClass {
        NeedsClass(WithInterface dependency) {}
    }

    /** Setter-style cycle: Spring hands out the proxy before the bean is complete. */
    @Service
    static class CircleA {
        @Autowired
        private CircleB other;

        String go() {
            return other.name();
        }

        String name() {
            return "ok";
        }
    }

    @Service
    static class CircleB {
        @Autowired
        private CircleA other;

        String name() {
            return other.name();
        }
    }
}
