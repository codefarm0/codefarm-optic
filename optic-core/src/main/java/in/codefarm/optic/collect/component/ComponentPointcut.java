package in.codefarm.optic.collect.component;

import io.micrometer.observation.annotation.Observed;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import org.springframework.aop.ClassFilter;
import org.springframework.aop.MethodMatcher;
import org.springframework.aop.Pointcut;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.StaticMethodMatcher;
import org.springframework.util.ReflectionUtils;

/** Selects the traced methods of eligible components (LLD §19.3). */
public final class ComponentPointcut extends StaticMethodMatcher implements Pointcut {

    private final ComponentEligibility eligibility;
    private final boolean observedAnnotations;

    /**
     * @param observedAnnotations whether {@code @Observed} methods already get a span of their own
     */
    public ComponentPointcut(ComponentEligibility eligibility, boolean observedAnnotations) {
        this.eligibility = eligibility;
        this.observedAnnotations = observedAnnotations;
    }

    @Override
    public ClassFilter getClassFilter() {
        return eligibility;
    }

    @Override
    public MethodMatcher getMethodMatcher() {
        return this;
    }

    @Override
    public boolean matches(Method method, Class<?> targetClass) {
        return !ReflectionUtils.isObjectMethod(method)
                && !method.isSynthetic()
                && !(observedAnnotations && isObserved(method, targetClass));
    }

    /** Same rule as Micrometer's {@code ObservedAspect}: on the method, or on the class that declares it. */
    private static boolean isObserved(Method method, Class<?> targetClass) {
        Method called = Proxy.isProxyClass(targetClass) ? method : AopUtils.getMostSpecificMethod(method, targetClass);
        return called.isAnnotationPresent(Observed.class)
                || called.getDeclaringClass().isAnnotationPresent(Observed.class);
    }
}
