package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.api.MicrometerOpticMetrics;
import in.codefarm.optic.api.OpticMetrics;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.business.BusinessMeterSampler;
import in.codefarm.optic.collect.business.BusinessMetricRegistrar;
import in.codefarm.optic.collect.business.BusinessMetricRule;
import in.codefarm.optic.collect.business.BusinessTimings;
import in.codefarm.optic.collect.business.TagValueGuard;
import in.codefarm.optic.store.spi.MetricStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.aop.Advisor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.env.Environment;

/** Business metrics: {@link OpticMetrics}, config-driven rules and the meter sampler (LLD §8.5). */
@AutoConfiguration(after = OpticCoreAutoConfiguration.class)
@ConditionalOnBean(SignalBuffer.class)
@ConditionalOnBooleanProperty(name = "optic.business.enabled", matchIfMissing = true)
public final class OpticBusinessAutoConfiguration {

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static BusinessTimings opticBusinessTimings() {
        return new BusinessTimings();
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static TagValueGuard opticTagValueGuard(Environment environment) {
        return new TagValueGuard(businessSettings(environment).maxTagValues());
    }

    @Bean
    @ConditionalOnMissingBean
    OpticMetrics opticMetrics(ObjectProvider<MeterRegistry> registry) {
        return new MicrometerOpticMetrics(registrySupplier(registry));
    }

    @Bean
    @ConditionalOnMissingBean
    BusinessMeterSampler opticBusinessMeterSampler(
            ObjectProvider<MeterRegistry> registry,
            MetricStore metricStore,
            BusinessTimings timings,
            OpticProperties properties) {
        return new BusinessMeterSampler(
                registrySupplier(registry),
                metricStore,
                timings,
                properties.metrics().resolution());
    }

    /**
     * Advisors are created while bean post-processors are registered. Binding from the Environment instead of
     * injecting {@link OpticProperties} keeps that bean (and its post-processing) out of that early phase.
     */
    static OpticProperties.Business businessSettings(Environment environment) {
        return Binder.get(environment).bindOrCreate("optic.business", OpticProperties.Business.class);
    }

    /** Lazily resolved so that creating Optic beans never forces the meter registry to initialise early. */
    static Supplier<MeterRegistry> registrySupplier(ObjectProvider<MeterRegistry> registry) {
        return () -> registry.getIfAvailable(() -> Metrics.globalRegistry);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(
            name = {"org.springframework.aop.aspectj.AspectJExpressionPointcut", "org.aspectj.weaver.Advice"})
    @ConditionalOnProperty(name = "optic.business.metrics[0].name")
    static final class ConfigDrivenRules {

        @Bean
        @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
        static Advisor opticBusinessMetricsAdvisor(
                Environment environment,
                ObjectProvider<MeterRegistry> registry,
                TagValueGuard guard,
                BusinessTimings timings) {
            List<BusinessMetricRule> rules = businessSettings(environment).metrics().stream()
                    .map(rule -> new BusinessMetricRule(
                            rule.name(), rule.type(), rule.pointcut(), rule.when(), rule.tags(), rule.recordFailures()))
                    .toList();
            return BusinessMetricRegistrar.advisor(rules, registrySupplier(registry), guard, timings);
        }
    }
}
