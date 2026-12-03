package in.codefarm.optic.collect.business;

import in.codefarm.optic.collect.business.ConfigDrivenMetricInterceptor.CompiledRule;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.aspectj.weaver.tools.PointcutParser;
import org.springframework.aop.Advisor;
import org.springframework.aop.Pointcut;
import org.springframework.aop.aspectj.AspectJExpressionPointcut;
import org.springframework.aop.support.ComposablePointcut;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.expression.Expression;
import org.springframework.expression.ParseException;
import org.springframework.expression.spel.standard.SpelExpressionParser;

/**
 * Builds the single {@link Advisor} for all config-driven rules: one AspectJ pointcut per rule, combined with a union
 * (LLD §8.5a). Invalid pointcuts or SpEL fail fast with a message naming the rule.
 */
public final class BusinessMetricRegistrar {

    private static final SpelExpressionParser PARSER = new SpelExpressionParser();

    private BusinessMetricRegistrar() {}

    public static Advisor advisor(
            List<BusinessMetricRule> rules,
            Supplier<MeterRegistry> registry,
            TagValueGuard guard,
            BusinessTimings timings) {
        if (rules.isEmpty()) {
            throw new IllegalArgumentException("At least one rule is required");
        }
        List<CompiledRule> compiled =
                rules.stream().map(BusinessMetricRegistrar::compile).toList();
        // AspectJExpressionPointcut is a Pointcut, ClassFilter and MethodMatcher at once; the casts pick the Pointcut
        // API.
        ComposablePointcut union =
                new ComposablePointcut((Pointcut) compiled.getFirst().pointcut());
        for (CompiledRule rule : compiled.subList(1, compiled.size())) {
            union = union.union((Pointcut) rule.pointcut());
        }
        var advisor = new DefaultPointcutAdvisor(
                union, new ConfigDrivenMetricInterceptor(compiled, registry, guard, timings));
        advisor.setOrder(0);
        return advisor;
    }

    static CompiledRule compile(BusinessMetricRule rule) {
        var pointcut = new AspectJExpressionPointcut();
        pointcut.setExpression(rule.pointcut());
        try {
            // Spring's pointcut treats an unparsable expression as "matches nothing" and only logs at debug, so
            // validate with AspectJ directly to fail fast with the rule name (LLD §8.5).
            PointcutParser.getPointcutParserSupportingAllPrimitivesAndUsingSpecifiedClassloaderForResolution(
                            BusinessMetricRegistrar.class.getClassLoader())
                    .parsePointcutExpression(rule.pointcut());
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                    "Invalid pointcut for Optic business metric '" + rule.name() + "': " + e.getMessage(), e);
        }
        Map<String, Expression> tags = new LinkedHashMap<>();
        rule.tags().forEach((key, spel) -> tags.put(key, parse(rule, "tags." + key, spel)));
        return new CompiledRule(rule, pointcut, rule.when() == null ? null : parse(rule, "when", rule.when()), tags);
    }

    private static Expression parse(BusinessMetricRule rule, String field, String spel) {
        try {
            return PARSER.parseExpression(spel);
        } catch (ParseException e) {
            throw new IllegalStateException(
                    "Invalid SpEL in Optic business metric '" + rule.name() + "' (" + field + "): " + e.getMessage(),
                    e);
        }
    }
}
