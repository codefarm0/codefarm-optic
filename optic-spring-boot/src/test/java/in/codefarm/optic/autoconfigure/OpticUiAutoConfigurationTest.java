package in.codefarm.optic.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.ui.web.OverviewController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class OpticUiAutoConfigurationTest {

    private static final AutoConfigurations OPTIC =
            AutoConfigurations.of(OpticCoreAutoConfiguration.class, OpticUiAutoConfiguration.class);

    @Test
    void roleAccessWithoutSpringSecurityFailsFast() {
        new WebApplicationContextRunner()
                .withConfiguration(OPTIC)
                .withClassLoader(new FilteredClassLoader("org.springframework.security"))
                .withPropertyValues("optic.ui.access=ROLE")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("optic.ui.access=ROLE requires Spring Security"));
    }

    @Test
    void skipsReactiveApplications() {
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(OPTIC)
                .run(context -> assertThat(context).doesNotHaveBean(OverviewController.class));
    }

    @Test
    void skipsWhenThymeleafIsMissing() {
        new WebApplicationContextRunner()
                .withConfiguration(OPTIC)
                .withClassLoader(new FilteredClassLoader("org.thymeleaf"))
                .run(context -> assertThat(context).doesNotHaveBean(OverviewController.class));
    }

    @Test
    void skipsWhenUiDisabled() {
        new WebApplicationContextRunner()
                .withConfiguration(OPTIC)
                .withPropertyValues("optic.ui.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(OverviewController.class));
    }
}
