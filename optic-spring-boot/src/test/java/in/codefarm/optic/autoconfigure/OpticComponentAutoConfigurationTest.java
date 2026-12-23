package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.component.ComponentEligibility;
import in.codefarm.optic.collect.component.ComponentSpanInterceptor;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.contextpropagation.ObservationAwareSpanThreadLocalAccessor;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.stereotype.Service;

class OpticComponentAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    AopAutoConfiguration.class,
                    OpticCoreAutoConfiguration.class,
                    OpticComponentAutoConfiguration.class))
            .withUserConfiguration(Application.class);

    private final ApplicationContextRunner asyncRunner = runner.withConfiguration(
                    AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(AsyncApplication.class);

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

    @Test
    void asyncCallNestsUnderItsCallerWhenContextIsPropagated() {
        for (boolean virtualThreads : List.of(false, true)) {
            asyncRunner
                    .withPropertyValues(
                            "spring.task.execution.propagate-context=true",
                            "spring.threads.virtual.enabled=" + virtualThreads)
                    .run(context -> {
                        var tracing = context.getBean(Tracing.class);
                        tracedCalls(tracing, () -> context.getBean(Mailer.class).send());

                        assertThat(parentOf("AsyncSender.deliver", tracing)).isEqualTo("Mailer.send");
                        assertThat(parentOf("Names.name", tracing)).isEqualTo("AsyncSender.deliver");
                    });
        }
    }

    @Test
    void asyncCallIsNotRecordedWithoutContextPropagation() {
        asyncRunner.run(context -> assertThat(tracedCalls(
                        context.getBean(Tracing.class),
                        () -> context.getBean(Mailer.class).send()))
                .containsExactly("Mailer.send", "request"));
    }

    @Test
    void asyncCallsShareTheLimitOfTheirTrace() {
        asyncRunner
                .withPropertyValues(
                        "spring.task.execution.propagate-context=true", "optic.traces.components.max-per-trace=2")
                .run(context -> {
                    assertThat(tracedCalls(
                                    context.getBean(Tracing.class),
                                    () -> context.getBean(Mailer.class).send()))
                            .containsExactly("AsyncSender.deliver", "Mailer.send", "request");
                    assertThat(context.getBean(ComponentSpanInterceptor.class).dropped())
                            .isEqualTo(1);
                });
    }

    @Test
    void removesItsSpanAccessorWhenTheContextCloses() {
        asyncRunner.run(context -> assertThat(spanAccessors()).hasSize(1));

        assertThat(spanAccessors()).isEmpty();
    }

    @Test
    void keepsAnExistingSpanAccessor() {
        var existing = new ObservationAwareSpanThreadLocalAccessor(Tracer.NOOP);
        ContextRegistry.getInstance().registerThreadLocalAccessor(existing);
        try {
            asyncRunner.run(context -> assertThat(spanAccessors()).containsExactly(existing));

            assertThat(spanAccessors()).containsExactly(existing);
        } finally {
            ContextRegistry.getInstance().removeThreadLocalAccessor(ObservationAwareSpanThreadLocalAccessor.KEY);
        }
    }

    @Test
    void registersNoSpanAccessorWhenSwitchedOffOrWithoutTracing() {
        asyncRunner
                .withPropertyValues("optic.traces.components.enabled=false")
                .run(context -> assertThat(spanAccessors()).isEmpty());
        new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(OpticCoreAutoConfiguration.class, OpticComponentAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(spanAccessors()).isEmpty();
                });
    }

    @Test
    void worksWithoutContextPropagationLibrary() {
        new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(OpticCoreAutoConfiguration.class, OpticComponentAutoConfiguration.class))
                .withClassLoader(new FilteredClassLoader("io.micrometer.context"))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasBean("opticComponentAdvisor")
                        .doesNotHaveBean(SpanContextPropagation.class));
    }

    private static List<ThreadLocalAccessor<?>> spanAccessors() {
        return ContextRegistry.getInstance().getThreadLocalAccessors().stream()
                .filter(accessor -> ObservationAwareSpanThreadLocalAccessor.KEY.equals(accessor.key()))
                .toList();
    }

    private static String parentOf(String name, Tracing tracing) {
        List<SpanData> spans = tracing.exporter().getFinishedSpanItems();
        String parentId = spans.stream()
                .filter(span -> span.getName().equals(name))
                .findFirst()
                .orElseThrow()
                .getParentSpanId();
        return spans.stream()
                .filter(span -> span.getSpanId().equals(parentId))
                .findFirst()
                .orElseThrow()
                .getName();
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

    @Configuration(proxyBeanMethods = false)
    @EnableAsync
    @Import({Mailer.class, AsyncSender.class})
    static class AsyncApplication {

        @Bean
        ObservationRegistry observationRegistry() {
            return ObservationRegistry.create();
        }
    }

    @Service
    static class Mailer {
        private final AsyncSender sender;

        Mailer(AsyncSender sender) {
            this.sender = sender;
        }

        void send() {
            sender.deliver().join();
        }
    }

    @Service
    static class AsyncSender {
        private final Names names;

        AsyncSender(Names names) {
            this.names = names;
        }

        @Async
        CompletableFuture<String> deliver() {
            return CompletableFuture.completedFuture(names.name());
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
