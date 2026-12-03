package in.codefarm.optic.collect.business;

import in.codefarm.optic.api.OpticMetrics;
import in.codefarm.optic.model.BusinessMetricType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.aspectj.AspectJExpressionPointcut;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.Expression;

/**
 * Records config-driven business metrics around matched methods (LLD §8.5a). Measurement never fails the business
 * call: SpEL errors are counted as {@code optic.business.eval.failures{metric}} and the tag becomes {@code unknown}.
 */
public final class ConfigDrivenMetricInterceptor implements MethodInterceptor {

    static final String UNKNOWN = "unknown";
    static final String OUTCOME = "outcome";

    private final List<CompiledRule> rules;
    private final Supplier<MeterRegistry> registry;
    private final TagValueGuard guard;
    private final BusinessTimings timings;
    private final ParameterNameDiscoverer parameterNames = new DefaultParameterNameDiscoverer();
    private final Map<MethodKey, List<CompiledRule>> rulesByMethod = new ConcurrentHashMap<>();

    ConfigDrivenMetricInterceptor(
            List<CompiledRule> rules, Supplier<MeterRegistry> registry, TagValueGuard guard, BusinessTimings timings) {
        this.rules = List.copyOf(rules);
        this.registry = registry;
        this.guard = guard;
        this.timings = timings;
    }

    @Override
    public @Nullable Object invoke(MethodInvocation invocation) throws Throwable {
        Method method = invocation.getMethod();
        Class<?> targetClass = invocation.getThis() == null
                ? method.getDeclaringClass()
                : AopUtils.getTargetClass(invocation.getThis());
        List<CompiledRule> applicable = rulesByMethod.computeIfAbsent(
                new MethodKey(method, targetClass), key -> matching(key.method(), key.targetClass()));
        if (applicable.isEmpty()) {
            return invocation.proceed();
        }
        long start = System.nanoTime();
        Object result;
        try {
            result = invocation.proceed();
        } catch (Throwable failure) {
            record(applicable, invocation, null, failure, System.nanoTime() - start);
            throw failure;
        }
        record(applicable, invocation, result, null, System.nanoTime() - start);
        return result;
    }

    private List<CompiledRule> matching(Method method, Class<?> targetClass) {
        List<CompiledRule> matched = new ArrayList<>();
        for (CompiledRule rule : rules) {
            if (rule.pointcut().matches(method, targetClass)) {
                matched.add(rule);
            }
        }
        return List.copyOf(matched);
    }

    private void record(
            List<CompiledRule> applicable,
            MethodInvocation invocation,
            @Nullable Object result,
            @Nullable Throwable failure,
            long nanos) {
        for (CompiledRule rule : applicable) {
            try {
                recordRule(rule, invocation, result, failure, nanos);
            } catch (RuntimeException e) {
                // Boundary: an unexpected measurement error must never reach the business call.
                countEvaluationFailure(rule);
            }
        }
    }

    private void recordRule(
            CompiledRule rule,
            MethodInvocation invocation,
            @Nullable Object result,
            @Nullable Throwable failure,
            long nanos) {
        if (failure != null && !rule.rule().recordFailures()) {
            return;
        }
        MethodBasedEvaluationContext context = context(invocation, result);
        if (failure == null && rule.when() != null && !isTrue(rule, rule.when(), context)) {
            return;
        }
        List<Tag> tags = tags(rule, context);
        if (rule.rule().recordFailures()) {
            tags.add(Tag.of(OUTCOME, failure == null ? "success" : "error"));
        }
        tags.add(Tag.of(OpticMetrics.BUSINESS_TAG, "true"));
        String name = rule.rule().name();
        if (rule.rule().type() == BusinessMetricType.TIMER) {
            Timer timer = Timer.builder(name).tags(tags).register(registry.get());
            timer.record(nanos, TimeUnit.NANOSECONDS);
            timings.record(timer.getId(), nanos);
        } else {
            Counter.builder(name).tags(tags).register(registry.get()).increment();
        }
    }

    private MethodBasedEvaluationContext context(MethodInvocation invocation, @Nullable Object result) {
        Object[] args = invocation.getArguments();
        var context = new MethodBasedEvaluationContext(null, invocation.getMethod(), args, parameterNames);
        context.setVariable("args", args);
        context.setVariable("result", result);
        context.setVariable("method", invocation.getMethod());
        return context;
    }

    private boolean isTrue(CompiledRule rule, Expression when, MethodBasedEvaluationContext context) {
        try {
            return Boolean.TRUE.equals(when.getValue(context, Boolean.class));
        } catch (RuntimeException e) {
            countEvaluationFailure(rule);
            return false;
        }
    }

    private List<Tag> tags(CompiledRule rule, MethodBasedEvaluationContext context) {
        List<Tag> tags = new ArrayList<>(rule.tags().size() + 2);
        rule.tags().forEach((key, expression) -> {
            String value;
            try {
                Object raw = expression.getValue(context);
                value = raw == null ? "none" : String.valueOf(raw);
            } catch (RuntimeException e) {
                countEvaluationFailure(rule);
                value = UNKNOWN;
            }
            tags.add(Tag.of(key, guard.guard(rule.rule().name(), key, value)));
        });
        return tags;
    }

    private void countEvaluationFailure(CompiledRule rule) {
        Counter.builder("optic.business.eval.failures")
                .description("SpEL evaluation failures in config-driven business metrics")
                .tag("metric", rule.rule().name())
                .tag("optic.internal", "true")
                .register(registry.get())
                .increment();
    }

    record CompiledRule(
            BusinessMetricRule rule,
            AspectJExpressionPointcut pointcut,
            @Nullable Expression when,
            Map<String, Expression> tags) {}

    private record MethodKey(Method method, Class<?> targetClass) {}
}
