package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.collect.component.ComponentEligibility;
import in.codefarm.optic.collect.component.ComponentPointcut;
import in.codefarm.optic.collect.component.ComponentSpanInterceptor;
import io.micrometer.context.ContextRegistry;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import java.util.List;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

/** Request path: a span for each call into an application component (LLD §19.4). */
@AutoConfiguration(after = OpticCoreAutoConfiguration.class)
@ConditionalOnBean(SignalBuffer.class)
@ConditionalOnBooleanProperty(name = "optic.traces.enabled", matchIfMissing = true)
@ConditionalOnBooleanProperty(name = "optic.traces.components.enabled", matchIfMissing = true)
@ConditionalOnClass(name = {"org.springframework.aop.Advisor", "io.micrometer.tracing.Tracer"})
public final class OpticComponentAutoConfiguration {

    // Outside @Transactional, so a service span includes the commit.
    private static final int ADVISOR_ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static ComponentEligibility opticComponentEligibility(Environment environment, BeanFactory beanFactory) {
        List<String> packages = traceSettings(environment).components().packages();
        if (packages.isEmpty() && AutoConfigurationPackages.has(beanFactory)) {
            packages = AutoConfigurationPackages.get(beanFactory);
        }
        return new ComponentEligibility(packages, usesClassProxies(environment));
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static ComponentSpanInterceptor opticComponentSpanInterceptor(
            Environment environment, ObjectProvider<Tracer> tracer, ComponentEligibility eligibility) {
        return new ComponentSpanInterceptor(
                tracer::getIfUnique,
                eligibility,
                traceSettings(environment).components().maxPerTrace());
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor opticComponentAdvisor(
            Environment environment, ComponentEligibility eligibility, ComponentSpanInterceptor interceptor) {
        var advisor = new DefaultPointcutAdvisor(
                new ComponentPointcut(eligibility, tracesObservedAnnotations(environment)), interceptor);
        advisor.setOrder(ADVISOR_ORDER);
        return advisor;
    }

    @Bean
    MeterBinder opticComponentMetrics(ComponentSpanInterceptor interceptor) {
        return registry -> {
            FunctionCounter.builder("optic.components.dropped", interceptor, ComponentSpanInterceptor::dropped)
                    .description(
                            "Component calls not recorded because optic.traces.components.max-per-trace was reached")
                    .tag(SignalFlusher.INTERNAL_TAG, "true")
                    .register(registry);
            FunctionCounter.builder("optic.components.failures", interceptor, ComponentSpanInterceptor::failures)
                    .description("Component calls not recorded because of an error")
                    .tag(SignalFlusher.INTERNAL_TAG, "true")
                    .register(registry);
        };
    }

    /** Bound from the Environment for the same reason as {@link OpticBusinessAutoConfiguration#businessSettings}. */
    private static OpticProperties.Traces traceSettings(Environment environment) {
        return Binder.get(environment).bindOrCreate("optic.traces", OpticProperties.Traces.class);
    }

    /** With Boot's AOP auto-configuration off, Spring falls back to interface proxies. */
    private static boolean usesClassProxies(Environment environment) {
        return environment.getProperty("spring.aop.auto", Boolean.class, true)
                && environment.getProperty("spring.aop.proxy-target-class", Boolean.class, true);
    }

    private static boolean tracesObservedAnnotations(Environment environment) {
        return environment.getProperty("management.observations.annotations.enabled", Boolean.class, false)
                && ClassUtils.isPresent(
                        "org.aspectj.weaver.Advice", OpticComponentAutoConfiguration.class.getClassLoader());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "io.micrometer.context.ContextRegistry")
    static class ContextPropagationConfiguration {

        @Bean
        SpanContextPropagation opticSpanContextPropagation(
                ObjectProvider<Tracer> tracer, ObjectProvider<ObservationRegistry> observations) {
            return SpanContextPropagation.register(
                    ContextRegistry.getInstance(), tracer.getIfUnique(), observations.getIfUnique());
        }
    }
}
