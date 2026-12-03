package in.codefarm.optic.collect.business;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.codefarm.optic.model.BusinessMetricType;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;

class ConfigDrivenMetricInterceptorTest {

    private static final String SHOP = "in.codefarm.optic.collect.business.ConfigDrivenMetricInterceptorTest.Shop";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final BusinessTimings timings = new BusinessTimings();

    @Test
    void countsMatchingCallsWithSpelTagsAndCondition() {
        Shop shop = proxy(new BusinessMetricRule(
                "orders.placed",
                BusinessMetricType.COUNTER,
                "execution(* " + SHOP + ".place(..))",
                "#result != null",
                Map.of("channel", "#args[0]"),
                false));

        shop.place("web");
        shop.place("web");
        shop.place("app");
        shop.place(null);

        assertThat(registry.get("orders.placed")
                        .tag("channel", "web")
                        .tag("optic.business", "true")
                        .counter()
                        .count())
                .isEqualTo(2);
        assertThat(registry.get("orders.placed").tag("channel", "app").counter().count())
                .isEqualTo(1);
        assertThat(registry.find("orders.placed").tag("channel", "none").counter())
                .isNull();
    }

    @Test
    void timesCallsAndRecordsFailuresWithOutcomeTag() {
        Shop shop = proxy(new BusinessMetricRule(
                "payment.duration",
                BusinessMetricType.TIMER,
                "execution(* " + SHOP + ".charge(..))",
                null,
                Map.of(),
                true));

        shop.charge(false);
        assertThatThrownBy(() -> shop.charge(true)).isInstanceOf(IllegalStateException.class);

        Timer success =
                registry.get("payment.duration").tag("outcome", "success").timer();
        Timer error = registry.get("payment.duration").tag("outcome", "error").timer();
        assertThat(success.count()).isEqualTo(1);
        assertThat(error.count()).isEqualTo(1);
        assertThat(timings.snapshot(success.getId()).totalCount()).isEqualTo(1);
    }

    @Test
    void failedSpelBecomesUnknownTagAndNeverFailsTheCall() {
        Shop shop = proxy(new BusinessMetricRule(
                "orders.placed",
                BusinessMetricType.COUNTER,
                "execution(* " + SHOP + ".place(..))",
                null,
                Map.of("tier", "#args[0].tier()"),
                false));

        assertThat(shop.place("web")).isEqualTo("order-web");

        assertThat(registry.get("orders.placed")
                        .tag("tier", "unknown")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("optic.business.eval.failures")
                        .tag("metric", "orders.placed")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void collapsesTagValuesBeyondLimit() {
        var guard = new TagValueGuard(2);
        var advisor = BusinessMetricRegistrar.advisor(
                List.of(new BusinessMetricRule(
                        "orders.placed",
                        BusinessMetricType.COUNTER,
                        "execution(* " + SHOP + ".place(..))",
                        null,
                        Map.of("channel", "#args[0]"),
                        false)),
                () -> registry,
                guard,
                timings);
        var factory = new ProxyFactory(new Shop());
        factory.addAdvisor(advisor);
        Shop shop = (Shop) factory.getProxy();

        shop.place("a");
        shop.place("b");
        shop.place("c");
        shop.place("d");

        assertThat(registry.get("orders.placed")
                        .tag("channel", TagValueGuard.OTHER)
                        .counter()
                        .count())
                .isEqualTo(2);
    }

    @Test
    void invalidPointcutFailsWithRuleName() {
        assertThatIllegalStateException()
                .isThrownBy(() -> BusinessMetricRegistrar.compile(new BusinessMetricRule(
                        "broken.metric", BusinessMetricType.COUNTER, "execution(* (", null, Map.of(), false)))
                .withMessageContaining("broken.metric");
    }

    @Test
    void invalidSpelFailsWithRuleName() {
        assertThatIllegalStateException()
                .isThrownBy(() -> BusinessMetricRegistrar.compile(new BusinessMetricRule(
                        "broken.spel",
                        BusinessMetricType.COUNTER,
                        "execution(* " + SHOP + ".place(..))",
                        "#result ==",
                        Map.of(),
                        false)))
                .withMessageContaining("broken.spel")
                .withMessageContaining("when");
    }

    private Shop proxy(BusinessMetricRule rule) {
        var factory = new ProxyFactory(new Shop());
        factory.addAdvisor(
                BusinessMetricRegistrar.advisor(List.of(rule), () -> registry, new TagValueGuard(50), timings));
        return (Shop) factory.getProxy();
    }

    public static class Shop {

        public String place(String channel) {
            return channel == null ? null : "order-" + channel;
        }

        public void charge(boolean fail) {
            if (fail) {
                throw new IllegalStateException("gateway timeout");
            }
        }
    }
}
