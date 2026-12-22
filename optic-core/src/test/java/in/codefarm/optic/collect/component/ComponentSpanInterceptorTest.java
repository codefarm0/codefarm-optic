package in.codefarm.optic.collect.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.observation.annotation.Observed;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;

class ComponentSpanInterceptorTest {

    private static final AttributeKey<String> KIND = AttributeKey.stringKey("optic.component");
    private static final AttributeKey<String> FUNCTION = AttributeKey.stringKey("code.function.name");
    private static final AttributeKey<String> DROPPED = AttributeKey.stringKey("optic.components.dropped");

    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final ComponentEligibility eligibility =
            new ComponentEligibility(List.of(getClass().getPackageName()), true);
    private SdkTracerProvider provider = provider(Sampler.alwaysOn());

    @AfterEach
    void closeProvider() {
        provider.close();
        assertThat(Context.current()).as("no scope leaked").isSameAs(Context.root());
    }

    @Test
    void recordsNestedCallsAsConnectedSpans() {
        ComponentSpanInterceptor interceptor = interceptor(this::tracer, 100);
        Orders orders = orders(interceptor);

        String result = inRequest(() -> orders.place("secret-argument"));

        assertThat(result).isEqualTo("item-1");
        SpanData root = span("request");
        SpanData place = span("Orders.place");
        SpanData find = span("Items.find");
        assertThat(place.getParentSpanId()).isEqualTo(root.getSpanId());
        assertThat(find.getParentSpanId()).isEqualTo(place.getSpanId());
        assertThat(place.getAttributes().get(KIND)).isEqualTo("service");
        assertThat(place.getAttributes().get(FUNCTION)).isEqualTo(Orders.class.getName() + ".place");
        assertThat(find.getAttributes().get(KIND)).isEqualTo("repository");
        assertThat(interceptor.failures()).isZero();
    }

    @Test
    void neverRecordsArgumentsOrResults() {
        Orders orders = orders(interceptor(this::tracer, 100));

        inRequest(() -> orders.place("secret-argument"));

        assertThat(exporter.getFinishedSpanItems())
                .allSatisfy(span -> assertThat(span.toString()).doesNotContain("secret-argument", "item-1"));
        assertThat(span("Orders.place").getAttributes().size()).isEqualTo(2);
    }

    @Test
    void recordsAndRethrowsTheSameException() {
        Orders orders = orders(interceptor(this::tracer, 100));
        var boom = new IllegalStateException("boom");

        assertThatThrownBy(() -> inRequest(() -> orders.fail(boom))).isSameAs(boom);

        SpanData failed = span("Orders.fail");
        assertThat(failed.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(failed.getEvents()).hasSize(1);
    }

    @Test
    void recordsNothingWithoutATrace() {
        AtomicInteger lookups = new AtomicInteger();
        Orders orders = orders(interceptor(
                () -> {
                    lookups.incrementAndGet();
                    return tracer();
                },
                100));

        assertThat(orders.place("a")).isEqualTo("item-1");

        assertThat(exporter.getFinishedSpanItems()).isEmpty();
        assertThat(lookups).as("tracer is not initialised early").hasValue(0);
    }

    @Test
    void recordsNothingInAnUnsampledTrace() {
        provider = provider(Sampler.alwaysOff());
        Orders orders = orders(interceptor(this::tracer, 100));

        assertThat(inRequest(() -> orders.place("a"))).isEqualTo("item-1");

        assertThat(exporter.getFinishedSpanItems()).isEmpty();
    }

    @Test
    void spendsTheBudgetOnCallersFirstAndReportsTheRest() {
        ComponentSpanInterceptor interceptor = interceptor(this::tracer, 3);
        Orders orders = orders(interceptor);

        inRequest(() -> orders.placeMany(5));

        SpanData outermost = span("Orders.placeMany");
        List<SpanData> finds = exporter.getFinishedSpanItems().stream()
                .filter(span -> span.getName().equals("Items.find"))
                .toList();
        assertThat(finds).hasSize(2).allMatch(span -> span.getParentSpanId().equals(outermost.getSpanId()));
        assertThat(finds).allMatch(span -> span.getAttributes().get(DROPPED) == null);
        assertThat(outermost.getAttributes().get(DROPPED)).isEqualTo("3");
        assertThat(interceptor.dropped()).isEqualTo(3);
    }

    @Test
    void everyTraceGetsItsOwnBudget() {
        ComponentSpanInterceptor interceptor = interceptor(this::tracer, 2);
        Orders orders = orders(interceptor);

        inRequest(() -> orders.place("a"));
        inRequest(() -> orders.place("b"));

        assertThat(interceptor.dropped()).isZero();
        assertThat(exporter.getFinishedSpanItems()).hasSize(6);
    }

    @Test
    void callsTheMethodOnceWhenTheTracerFailsBeforeIt() {
        ComponentSpanInterceptor interceptor = interceptor(
                () -> {
                    throw new IllegalStateException("tracer broken");
                },
                100);
        var target = new Items();
        Items items = proxy(target, interceptor);

        assertThat(inRequest(() -> items.find(1))).isEqualTo("item-1");

        assertThat(target.calls).hasValue(1);
        assertThat(interceptor.failures()).isEqualTo(1);
    }

    @Test
    void keepsResultAndExceptionWhenTheTracerFailsAfterTheCall() {
        ComponentSpanInterceptor interceptor = interceptor(() -> brokenScopeClose(tracer()), 100);
        var target = new Items();
        Items items = proxy(target, interceptor);
        var boom = new IllegalStateException("boom");

        assertThat(inRequest(() -> items.find(1))).isEqualTo("item-1");
        assertThatThrownBy(() -> inRequest(() -> items.fail(boom))).isSameAs(boom);

        assertThat(target.calls).hasValue(2);
        assertThat(interceptor.failures()).isEqualTo(2);
    }

    @Test
    void namesJdkProxiesAfterTheApplicationInterface() {
        ItemRepository repository = (ItemRepository) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ItemRepository.class}, (self, method, args) -> "found");
        var factory = new ProxyFactory(repository);
        factory.addAdvisor(advisor(interceptor(this::tracer, 100), false));
        ItemRepository traced = (ItemRepository) factory.getProxy();

        inRequest(traced::load);

        assertThat(span("ItemRepository.load").getAttributes().get(KIND)).isEqualTo("repository");
    }

    @Test
    void leavesObservedMethodsToTheirOwnSpan() {
        ComponentSpanInterceptor interceptor = interceptor(this::tracer, 100);
        var withAspect = new ComponentPointcut(eligibility, true);
        var withoutAspect = new ComponentPointcut(eligibility, false);

        assertThat(matches(withAspect, ObservedMethod.class, "observed")).isFalse();
        assertThat(matches(withAspect, ObservedMethod.class, "plain")).isTrue();
        assertThat(matches(withAspect, ObservedClass.class, "plain")).isFalse();
        assertThat(matches(withoutAspect, ObservedMethod.class, "observed")).isTrue();
        assertThat(interceptor.failures()).isZero();
    }

    @Test
    void ignoresObjectAndBridgeMethods() {
        var pointcut = new ComponentPointcut(eligibility, false);

        assertThat(matches(pointcut, Overrides.class, "toString")).isFalse();
        assertThat(matches(pointcut, Overrides.class, "hashCode")).isFalse();
        assertThat(java.util.Arrays.stream(Overrides.class.getDeclaredMethods())
                        .filter(method -> method.getName().equals("get")))
                .hasSize(2)
                .filteredOn(method -> pointcut.matches(method, Overrides.class))
                .singleElement()
                .matches(method -> !method.isBridge());
    }

    private static boolean matches(ComponentPointcut pointcut, Class<?> type, String method) {
        try {
            return pointcut.matches(type.getDeclaredMethod(method), type);
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private SdkTracerProvider provider(Sampler sampler) {
        return SdkTracerProvider.builder()
                .setSampler(sampler)
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build();
    }

    private Tracer tracer() {
        return new OtelTracer(provider.get("test"), new OtelCurrentTraceContext(), event -> {});
    }

    private static Tracer brokenScopeClose(Tracer tracer) {
        return (Tracer) Proxy.newProxyInstance(
                Tracer.class.getClassLoader(), new Class<?>[] {Tracer.class}, (self, method, args) -> {
                    Object result = method.invoke(tracer, args);
                    if (!method.getName().equals("withSpan")) {
                        return result;
                    }
                    return (Tracer.SpanInScope) () -> {
                        ((Tracer.SpanInScope) result).close();
                        throw new IllegalStateException("scope broken");
                    };
                });
    }

    private ComponentSpanInterceptor interceptor(Supplier<@Nullable Tracer> tracer, int maxPerTrace) {
        return new ComponentSpanInterceptor(tracer, eligibility, maxPerTrace);
    }

    private DefaultPointcutAdvisor advisor(ComponentSpanInterceptor interceptor, boolean observed) {
        return new DefaultPointcutAdvisor(new ComponentPointcut(eligibility, observed), interceptor);
    }

    private Orders orders(ComponentSpanInterceptor interceptor) {
        return proxy(new Orders(proxy(new Items(), interceptor)), interceptor);
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, ComponentSpanInterceptor interceptor) {
        var factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor(interceptor, false));
        return (T) factory.getProxy();
    }

    @SuppressWarnings("try")
    private <T> T inRequest(Supplier<T> work) {
        Span request = provider.get("test").spanBuilder("request").startSpan();
        try (Scope scope = request.makeCurrent()) {
            return work.get();
        } finally {
            request.end();
        }
    }

    private SpanData span(String name) {
        return exporter.getFinishedSpanItems().stream()
                .filter(span -> span.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no span " + name));
    }

    @Service
    static class Orders {
        private final Items items;

        Orders(Items items) {
            this.items = items;
        }

        String place(String request) {
            return items.find(1);
        }

        String placeMany(int count) {
            for (int i = 0; i < count; i++) {
                items.find(i);
            }
            return "done";
        }

        String fail(RuntimeException failure) {
            throw failure;
        }
    }

    @Repository
    static class Items {
        private final AtomicInteger calls = new AtomicInteger();

        String find(int id) {
            calls.incrementAndGet();
            return "item-1";
        }

        String fail(RuntimeException failure) {
            calls.incrementAndGet();
            throw failure;
        }
    }

    @Repository
    interface ItemRepository {
        String load();
    }

    @Service
    static class ObservedMethod {
        @Observed
        void observed() {}

        void plain() {}
    }

    @Service
    @Observed
    static class ObservedClass {
        void plain() {}
    }

    @Service
    static class Overrides implements Supplier<String> {
        @Override
        public String get() {
            return "x";
        }

        @Override
        public String toString() {
            return "x";
        }

        @Override
        public int hashCode() {
            return 1;
        }

        @Override
        public boolean equals(Object other) {
            return other == this;
        }
    }
}
