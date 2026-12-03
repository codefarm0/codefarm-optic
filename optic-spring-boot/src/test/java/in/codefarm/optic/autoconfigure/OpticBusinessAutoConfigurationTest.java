package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.api.OpticMetrics;
import in.codefarm.optic.collect.business.BusinessMeterSampler;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OpticBusinessAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(
                    AutoConfigurations.of(OpticCoreAutoConfiguration.class, OpticBusinessAutoConfiguration.class));

    @Test
    void registersOpticMetricsAndSamplerWithoutRules() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(OpticMetrics.class);
            assertThat(context).hasSingleBean(BusinessMeterSampler.class);
            assertThat(context).doesNotHaveBean(Advisor.class);
        });
    }

    @Test
    void registersOneAdvisorForConfiguredRules() {
        runner.withPropertyValues(
                        "optic.business.metrics[0].name=orders.placed",
                        "optic.business.metrics[0].pointcut=execution(* com.shop..*.place(..))",
                        "optic.business.metrics[1].name=payment.duration",
                        "optic.business.metrics[1].type=timer",
                        "optic.business.metrics[1].pointcut=execution(* com.shop..*.charge(..))")
                .run(context -> assertThat(context).hasSingleBean(Advisor.class));
    }

    @Test
    void invalidPointcutFailsStartupNamingTheRule() {
        runner.withPropertyValues(
                        "optic.business.metrics[0].name=broken.metric",
                        "optic.business.metrics[0].pointcut=execution(* (")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("Invalid pointcut for Optic business metric 'broken.metric'"));
    }

    @Test
    void gaugeRulesAreRejected() {
        runner.withPropertyValues(
                        "optic.business.metrics[0].name=cart.open",
                        "optic.business.metrics[0].type=gauge",
                        "optic.business.metrics[0].pointcut=execution(* com.shop..*.open(..))")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues("optic.business.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(OpticMetrics.class));
    }
}
