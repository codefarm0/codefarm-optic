package in.codefarm.optic.collect.component;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.ClassFilter;
import org.springframework.aot.hint.annotation.Reflective;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.annotation.MergedAnnotations.SearchStrategy;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

/**
 * Decides which bean classes get component spans. Proxying a class that was not proxied before can break the host
 * application, so a class is skipped, with a reason, whenever that is possible (LLD §19.3).
 */
public final class ComponentEligibility implements ClassFilter {

    // By name: core does not depend on the Servlet API, and the other types are matched the same way.
    private static final Set<String> SKIPPED_INTERFACES = Set.of(
            "jakarta.servlet.Filter",
            "jakarta.servlet.Servlet",
            "org.springframework.beans.factory.config.BeanPostProcessor",
            "org.springframework.beans.factory.config.BeanFactoryPostProcessor",
            "org.springframework.aop.Advisor",
            "org.aopalliance.aop.Advice",
            "org.springframework.aop.framework.AopInfrastructureBean");
    private static final List<String> SKIPPED_ANNOTATIONS = List.of(
            "org.aspectj.lang.annotation.Aspect",
            "org.springframework.context.annotation.Configuration",
            "org.springframework.boot.context.properties.ConfigurationProperties");

    private final List<String> packages;
    private final boolean classProxies;
    private final Map<Class<?>, Optional<String>> skipReasons = new ConcurrentHashMap<>();

    /**
     * @param packages packages, including their subpackages, whose components are traced
     * @param classProxies whether Spring creates class-based proxies for beans that implement interfaces
     */
    public ComponentEligibility(List<String> packages, boolean classProxies) {
        this.packages = List.copyOf(packages);
        this.classProxies = classProxies;
    }

    @Override
    public boolean matches(Class<?> beanClass) {
        if (Proxy.isProxyClass(beanClass)) {
            Optional<Class<?>> type = applicationInterface(beanClass);
            type.ifPresent(found -> skipReasons.putIfAbsent(found, Optional.empty()));
            return type.isPresent();
        }
        Class<?> type = ClassUtils.getUserClass(beanClass);
        return isInPackages(type)
                && AnnotatedElementUtils.hasAnnotation(type, Component.class)
                && skipReasons.computeIfAbsent(type, this::inspect).isEmpty();
    }

    /** Number of component types that are traced. */
    public long traced() {
        return skipReasons.values().stream().filter(Optional::isEmpty).count();
    }

    /** Component classes that are not traced, by class name, with the reason. */
    public SortedMap<String, String> skipped() {
        SortedMap<String, String> skipped = new TreeMap<>();
        skipReasons.forEach((type, reason) -> reason.ifPresent(text -> skipped.put(type.getName(), text)));
        return skipped;
    }

    /** The type a developer recognises: the application's class, or its interface for JDK proxies. */
    Class<?> componentType(Class<?> beanClass) {
        return Proxy.isProxyClass(beanClass)
                ? applicationInterface(beanClass).orElse(beanClass)
                : ClassUtils.getUserClass(beanClass);
    }

    private Optional<Class<?>> applicationInterface(Class<?> proxyClass) {
        return Stream.<Class<?>>of(proxyClass.getInterfaces())
                .filter(this::isInPackages)
                .findFirst();
    }

    private boolean isInPackages(Class<?> type) {
        return packages.stream()
                .anyMatch(name ->
                        type.getPackageName().equals(name) || type.getName().startsWith(name + "."));
    }

    private Optional<String> inspect(Class<?> type) {
        try {
            return Optional.ofNullable(skipReason(type));
        } catch (RuntimeException | LinkageError e) {
            // Boundary: a class whose members can't be loaded must not fail the host's startup.
            return Optional.of("class could not be inspected");
        }
    }

    private @Nullable String skipReason(Class<?> type) {
        String reason = declarationReason(type);
        if (reason == null) {
            reason = roleReason(type);
        }
        if (reason == null && !classProxies && ClassUtils.getAllInterfacesForClass(type).length > 0) {
            reason = "implements an interface while class proxies are off";
        }
        for (Class<?> level = type; reason == null && level != null && level != Object.class; ) {
            reason = memberReason(type, level);
            level = level.getSuperclass();
        }
        return reason;
    }

    private static @Nullable String declarationReason(Class<?> type) {
        if (type.isRecord()) {
            return "record";
        }
        if (Modifier.isFinal(type.getModifiers())) {
            return "final class";
        }
        if (type.isSealed()) {
            return "sealed class";
        }
        if (Modifier.isPrivate(type.getModifiers())) {
            return "private class";
        }
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        return Arrays.stream(constructors).allMatch(constructor -> Modifier.isPrivate(constructor.getModifiers()))
                ? "only private constructors"
                : null;
    }

    private static @Nullable String roleReason(Class<?> type) {
        for (Class<?> implemented : ClassUtils.getAllInterfacesForClass(type)) {
            Class<?> skipped = skippedInterface(implemented);
            if (skipped != null) {
                return "implements " + skipped.getSimpleName();
            }
        }
        MergedAnnotations annotations = MergedAnnotations.from(type, SearchStrategy.TYPE_HIERARCHY);
        for (String name : SKIPPED_ANNOTATIONS) {
            if (annotations.isPresent(name)) {
                return "@" + ClassUtils.getShortName(name);
            }
        }
        return null;
    }

    private static @Nullable Class<?> skippedInterface(Class<?> type) {
        if (SKIPPED_INTERFACES.contains(type.getName())) {
            return type;
        }
        for (Class<?> parent : type.getInterfaces()) {
            Class<?> skipped = skippedInterface(parent);
            if (skipped != null) {
                return skipped;
            }
        }
        return null;
    }

    private static @Nullable String memberReason(Class<?> type, Class<?> level) {
        for (Method method : level.getDeclaredMethods()) {
            String problem = methodProblem(type, method);
            if (problem != null) {
                return problem + " " + level.getSimpleName() + "." + method.getName();
            }
        }
        for (Field field : level.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            boolean exposed = !Modifier.isPrivate(modifiers) && !Modifier.isProtected(modifiers);
            if (exposed && !Modifier.isStatic(modifiers) && !field.isSynthetic()) {
                return "non-private field " + level.getSimpleName() + "." + field.getName();
            }
        }
        return null;
    }

    /** Methods a class proxy can't override run on the proxy itself, whose fields are null. */
    private static @Nullable String methodProblem(Class<?> type, Method method) {
        int modifiers = method.getModifiers();
        if (Modifier.isStatic(modifiers) || method.isSynthetic()) {
            return null;
        }
        if (Modifier.isPrivate(modifiers)) {
            // Spring marks the annotations of methods it calls itself (@GetMapping, @EventListener, @Scheduled, …).
            // On a proxied bean such a private method fails at startup or sees null fields.
            return isCalledByFramework(method) ? "private annotated method" : null;
        }
        if (Modifier.isFinal(modifiers)) {
            return "final method";
        }
        boolean packagePrivate = !Modifier.isPublic(modifiers) && !Modifier.isProtected(modifiers);
        return packagePrivate && !method.getDeclaringClass().getPackageName().equals(type.getPackageName())
                ? "package-private method in another package"
                : null;
    }

    private static boolean isCalledByFramework(Method method) {
        Annotation[] annotations = method.getDeclaredAnnotations();
        return annotations.length > 0 && AnnotatedElementUtils.isAnnotated(method, Reflective.class);
    }
}
