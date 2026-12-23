package in.codefarm.optic.collect.component;

import in.codefarm.optic.model.SpanRecord;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.context.Scope;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.annotation.MergedAnnotations.SearchStrategy;

/**
 * Opens one child span per call into an application component, only inside a sampled trace (LLD §19.4). Arguments and
 * return values are never recorded. A failure in this class is counted and never reaches the business call.
 */
public final class ComponentSpanInterceptor implements MethodInterceptor {

    /** On the outermost component span: calls of this trace that were not recorded because of the limit. */
    public static final String DROPPED_ATTRIBUTE = "optic.components.dropped";

    private static final Logger log = LoggerFactory.getLogger(ComponentSpanInterceptor.class);
    private static final String FUNCTION_ATTRIBUTE = "code.function.name";

    private final Supplier<@Nullable Tracer> tracerSource;
    private final ComponentEligibility eligibility;
    private final int maxPerTrace;
    private final Map<MethodKey, Label> labels = new ConcurrentHashMap<>();
    private final LongAdder dropped = new LongAdder();
    private final LongAdder failures = new LongAdder();
    private final AtomicBoolean failureLogged = new AtomicBoolean();
    private volatile @Nullable Tracer tracer;

    /**
     * @param tracerSource called on the first sampled call, so that tracing is never initialised early
     */
    public ComponentSpanInterceptor(
            Supplier<@Nullable Tracer> tracerSource, ComponentEligibility eligibility, int maxPerTrace) {
        this.tracerSource = tracerSource;
        this.eligibility = eligibility;
        this.maxPerTrace = maxPerTrace;
    }

    @Override
    public @Nullable Object invoke(MethodInvocation call) throws Throwable {
        ComponentCall recorded = open(call);
        if (recorded == null) {
            return call.proceed();
        }
        Throwable failure = null;
        try {
            return call.proceed();
        } catch (Throwable e) {
            failure = e;
            throw e;
        } finally {
            close(recorded, failure);
        }
    }

    /** Calls left out because their trace reached the limit. */
    public long dropped() {
        return dropped.sum();
    }

    /** Calls that could not be recorded because of an error in Optic or the tracer. */
    public long failures() {
        return failures.sum();
    }

    private @Nullable ComponentCall open(MethodInvocation call) {
        try {
            ComponentBudget budget = ComponentBudget.current();
            boolean outermost = budget == null;
            if (budget == null) {
                if (!io.opentelemetry.api.trace.Span.current().getSpanContext().isSampled()) {
                    return null;
                }
                budget = new ComponentBudget(maxPerTrace);
            }
            if (!budget.tryAcquire()) {
                dropped.increment();
                return null;
            }
            Tracer current = tracer();
            return current == null ? null : start(current, label(call), outermost ? budget : null);
        } catch (RuntimeException | LinkageError e) {
            // Boundary: observability must never break the business call.
            countFailure(e);
            return null;
        }
    }

    private static ComponentCall start(Tracer tracer, Label label, @Nullable ComponentBudget ownBudget) {
        // Before the span: Micrometer spans keep the context they were created in and restore it in withSpan.
        Scope budgetScope = ownBudget == null ? Scope.noop() : ownBudget.makeCurrent();
        Span span = null;
        try {
            span = tracer.nextSpan()
                    .name(label.name())
                    .tag(FUNCTION_ATTRIBUTE, label.function())
                    .tag(SpanRecord.COMPONENT_ATTRIBUTE, label.componentKind())
                    .start();
            return new ComponentCall(span, tracer.withSpan(span), budgetScope, ownBudget);
        } catch (RuntimeException | LinkageError e) {
            // A scope left open would leak into the next request on this thread.
            budgetScope.close();
            if (span != null) {
                span.end();
            }
            throw e;
        }
    }

    private void close(ComponentCall call, @Nullable Throwable failure) {
        try {
            call.close(failure);
        } catch (RuntimeException | LinkageError e) {
            // Boundary: must not replace the result or the exception of the business call.
            countFailure(e);
        }
    }

    private @Nullable Tracer tracer() {
        Tracer resolved = tracer;
        if (resolved == null) {
            resolved = tracerSource.get();
            tracer = resolved;
        }
        return resolved;
    }

    private Label label(MethodInvocation call) {
        Method method = call.getMethod();
        Object target = call.getThis();
        Class<?> targetClass = target == null ? method.getDeclaringClass() : target.getClass();
        return labels.computeIfAbsent(new MethodKey(method, targetClass), this::createLabel);
    }

    private Label createLabel(MethodKey key) {
        Class<?> type = eligibility.componentType(key.targetClass());
        String method = "." + key.method().getName();
        return new Label(type.getSimpleName() + method, type.getName() + method, componentKind(type));
    }

    private static String componentKind(Class<?> type) {
        MergedAnnotations annotations = MergedAnnotations.from(type, SearchStrategy.TYPE_HIERARCHY);
        if (annotations.isPresent("org.springframework.stereotype.Controller")) {
            return "controller";
        }
        if (annotations.isPresent("org.springframework.stereotype.Service")) {
            return "service";
        }
        return annotations.isPresent("org.springframework.stereotype.Repository") || isSpringDataRepository(type)
                ? "repository"
                : "component";
    }

    /** By name: Spring Data is optional, and its repository interfaces usually carry no stereotype. */
    private static boolean isSpringDataRepository(Class<?> type) {
        if (type.getName().equals("org.springframework.data.repository.Repository")) {
            return true;
        }
        for (Class<?> parent : type.getInterfaces()) {
            if (isSpringDataRepository(parent)) {
                return true;
            }
        }
        return false;
    }

    private void countFailure(Throwable e) {
        failures.increment();
        if (failureLogged.compareAndSet(false, true)) {
            log.warn("Optic could not record a component call; further failures are only counted", e);
        }
    }

    private record MethodKey(Method method, Class<?> targetClass) {}

    private record Label(String name, String function, String componentKind) {}

    /** A started span with its open scopes; {@code ownBudget} is set on the outermost component of a trace. */
    private record ComponentCall(
            Span span,
            Tracer.SpanInScope spanScope,
            Scope budgetScope,
            @Nullable ComponentBudget ownBudget) {

        void close(@Nullable Throwable failure) {
            try (budgetScope;
                    spanScope) {
                if (failure != null) {
                    span.error(failure);
                }
                if (ownBudget != null && ownBudget.dropped() > 0) {
                    span.tag(DROPPED_ATTRIBUTE, String.valueOf(ownBudget.dropped()));
                }
            } finally {
                span.end();
            }
        }
    }
}
