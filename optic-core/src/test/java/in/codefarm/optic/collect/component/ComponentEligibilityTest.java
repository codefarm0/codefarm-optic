package in.codefarm.optic.collect.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import in.codefarm.optic.collect.component.other.ForeignBase;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServlet;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.stream.Stream;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.aspectj.lang.annotation.Aspect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.AopInfrastructureBean;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cglib.proxy.Enhancer;
import org.springframework.cglib.proxy.NoOp;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class ComponentEligibilityTest {

    private static final String PACKAGE = "in.codefarm.optic.collect.component";

    private final ComponentEligibility eligibility = new ComponentEligibility(List.of(PACKAGE), true);

    @ParameterizedTest
    @ValueSource(
            classes = {
                PlainComponent.class,
                PlainService.class,
                PlainController.class,
                PlainRestController.class,
                PlainRepository.class,
                WithInterface.class,
                HarmlessMembers.class,
                Inner.class
            })
    void tracesStereotypes(Class<?> type) {
        assertThat(eligibility.matches(type)).isTrue();
        assertThat(eligibility.skipped()).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("unsafeShapes")
    void skipsUnsafeShapeWithReason(Class<?> type, String reason) {
        assertThat(eligibility.matches(type)).isFalse();
        assertThat(eligibility.skipped()).containsEntry(type.getName(), reason);
    }

    static Stream<Arguments> unsafeShapes() {
        return Stream.of(
                arguments(RecordBean.class, "record"),
                arguments(FinalBean.class, "final class"),
                arguments(SealedBean.class, "sealed class"),
                arguments(PrivateBean.class, "private class"),
                arguments(PrivateConstructor.class, "only private constructors"),
                arguments(FinalMethod.class, "final method FinalMethod.go"),
                arguments(InheritsFinalMethod.class, "final method FinalBase.go"),
                arguments(PublicField.class, "non-private field PublicField.value"),
                arguments(PackagePrivateField.class, "non-private field PackagePrivateField.value"),
                arguments(PrivateHandler.class, "private annotated method PrivateHandler.go"),
                arguments(PrivateListener.class, "private annotated method PrivateListener.on"),
                arguments(PrivateSchedule.class, "private annotated method PrivateSchedule.tick"),
                arguments(ForeignChild.class, "package-private method in another package ForeignBase.hidden"),
                arguments(AFilter.class, "implements Filter"),
                arguments(AServlet.class, "implements Servlet"),
                arguments(APostProcessor.class, "implements BeanPostProcessor"),
                arguments(AFactoryPostProcessor.class, "implements BeanFactoryPostProcessor"),
                arguments(AnAdvisor.class, "implements Advisor"),
                arguments(AnAdvice.class, "implements Advice"),
                arguments(Infrastructure.class, "implements AopInfrastructureBean"),
                arguments(AnAspect.class, "@Aspect"),
                arguments(AConfiguration.class, "@Configuration"),
                arguments(Properties.class, "@ConfigurationProperties"));
    }

    @Test
    void ignoresClassesWithoutStereotypeOrOutsideThePackages() {
        assertThat(eligibility.matches(NoStereotype.class)).isFalse();
        assertThat(new ComponentEligibility(List.of("in.codefarm.optic.collect.comp"), true)
                        .matches(PlainService.class))
                .isFalse();
        assertThat(new ComponentEligibility(List.of(), true).matches(PlainService.class))
                .isFalse();
        assertThat(eligibility.skipped()).isEmpty();
    }

    @Test
    void skipsClassesWithInterfacesWhenClassProxiesAreOff() {
        var interfaceProxies = new ComponentEligibility(List.of(PACKAGE), false);

        assertThat(interfaceProxies.matches(WithInterface.class)).isFalse();
        assertThat(interfaceProxies.matches(PlainService.class)).isTrue();
        assertThat(interfaceProxies.skipped())
                .containsOnly(java.util.Map.entry(
                        WithInterface.class.getName(), "implements an interface while class proxies are off"));
    }

    @Test
    void tracesJdkProxiesOfApplicationInterfaces() {
        Object application = proxy(Runnable.class, Greeter.class);
        Object foreign = proxy(Runnable.class);

        assertThat(eligibility.matches(application.getClass())).isTrue();
        assertThat(eligibility.componentType(application.getClass())).isEqualTo(Greeter.class);
        assertThat(eligibility.matches(foreign.getClass())).isFalse();
    }

    @Test
    void looksThroughClassProxies() {
        Object proxied = Enhancer.create(PlainService.class, NoOp.INSTANCE);

        assertThat(eligibility.matches(proxied.getClass())).isTrue();
        assertThat(eligibility.componentType(proxied.getClass())).isEqualTo(PlainService.class);
    }

    private static Object proxy(Class<?>... interfaces) {
        return Proxy.newProxyInstance(
                ComponentEligibilityTest.class.getClassLoader(), interfaces, (self, method, args) -> null);
    }

    interface Greeter {}

    static class NoStereotype {}

    @Component
    static class PlainComponent {}

    @Service
    static class PlainService {}

    @Controller
    static class PlainController {}

    @RestController
    static class PlainRestController {}

    @Repository
    static class PlainRepository {}

    @Service
    static class WithInterface implements Greeter {}

    @Service
    static class HarmlessMembers {
        static final String CONSTANT = "x";
        protected String visibleToSubclasses = "x";
        private final String own = "x";

        static final void helper() {}

        @PostConstruct
        private void init() {}

        private final String unannotated() {
            return own;
        }

        String packagePrivate() {
            return unannotated();
        }
    }

    /** Non-static: the compiler adds a package-private synthetic field for the outer instance. */
    @Service
    class Inner {
        String outer() {
            return ComponentEligibilityTest.this.toString();
        }
    }

    @Component
    record RecordBean() {}

    @Component
    static final class FinalBean {}

    @Component
    static sealed class SealedBean permits SealedChild {}

    static final class SealedChild extends SealedBean {}

    @Component
    private static class PrivateBean {}

    @Component
    static class PrivateConstructor {
        private PrivateConstructor() {}
    }

    @Component
    static class FinalMethod {
        final void go() {}
    }

    static class FinalBase {
        protected final void go() {}
    }

    @Component
    static class InheritsFinalMethod extends FinalBase {}

    @Component
    static class PublicField {
        public String value = "x";
    }

    @Component
    static class PackagePrivateField {
        String value = "x";
    }

    @RestController
    static class PrivateHandler {
        @GetMapping("/go")
        private String go() {
            return "x";
        }
    }

    @Component
    static class PrivateListener {
        @EventListener
        private void on(String event) {}
    }

    @Component
    static class PrivateSchedule {
        @Scheduled(fixedDelay = 1000)
        private void tick() {}
    }

    @Component
    static class ForeignChild extends ForeignBase {}

    @Component
    static class AFilter implements Filter {
        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) {}
    }

    @Component
    @SuppressWarnings("serial")
    static class AServlet extends HttpServlet {}

    @Component
    static class APostProcessor implements BeanPostProcessor {}

    @Component
    static class AFactoryPostProcessor implements BeanFactoryPostProcessor {
        @Override
        public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {}
    }

    @Component
    @SuppressWarnings("serial")
    static class AnAdvisor extends DefaultPointcutAdvisor {}

    @Component
    static class AnAdvice implements MethodInterceptor {
        @Override
        public Object invoke(MethodInvocation invocation) throws Throwable {
            return invocation.proceed();
        }
    }

    @Component
    static class Infrastructure implements AopInfrastructureBean {}

    @Aspect
    @Component
    static class AnAspect {}

    @Configuration
    static class AConfiguration {}

    @Component
    @ConfigurationProperties("demo")
    static class Properties {}
}
