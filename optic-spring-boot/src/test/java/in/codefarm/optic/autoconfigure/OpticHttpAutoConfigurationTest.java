package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.autoconfigure.http.OpticHttpObservationHandler;
import in.codefarm.optic.autoconfigure.http.OpticObservationPredicate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class OpticHttpAutoConfigurationTest {

    private static final AutoConfigurations OPTIC =
            AutoConfigurations.of(OpticCoreAutoConfiguration.class, OpticHttpAutoConfiguration.class);

    @Test
    void registersHandlerAndPredicateInServletApp() {
        new WebApplicationContextRunner().withConfiguration(OPTIC).run(context -> {
            assertThat(context).hasSingleBean(OpticHttpObservationHandler.class);
            assertThat(context).hasSingleBean(OpticObservationPredicate.class);
        });
    }

    @Test
    void skipsNonWebApp() {
        new ApplicationContextRunner()
                .withConfiguration(OPTIC)
                .run(context -> assertThat(context).doesNotHaveBean(OpticHttpObservationHandler.class));
    }

    @Test
    void skipsWhenHttpCollectionDisabled() {
        new WebApplicationContextRunner()
                .withConfiguration(OPTIC)
                .withPropertyValues("optic.http.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(OpticHttpObservationHandler.class));
    }

    @Test
    void skipsWhenOpticDisabled() {
        new WebApplicationContextRunner()
                .withConfiguration(OPTIC)
                .withPropertyValues("optic.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(OpticHttpObservationHandler.class));
    }
}
