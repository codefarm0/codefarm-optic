package in.codefarm.optic.autoconfigure;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.contextpropagation.ObservationAwareSpanThreadLocalAccessor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.DisposableBean;

/**
 * Lets the current span travel with context propagation, so work handed to another thread nests under the component
 * that started it instead of under the HTTP span (LLD §19.5). Whether anything is propagated stays the choice of the
 * application, for example with {@code spring.task.execution.propagate-context}.
 */
final class SpanContextPropagation implements DisposableBean {

    private final ContextRegistry registry;
    private final @Nullable ThreadLocalAccessor<?> registered;

    private SpanContextPropagation(ContextRegistry registry, @Nullable ThreadLocalAccessor<?> registered) {
        this.registry = registry;
        this.registered = registered;
    }

    /** Registers nothing when tracing is not set up, or when the application already has a span accessor. */
    static SpanContextPropagation register(
            ContextRegistry registry, @Nullable Tracer tracer, @Nullable ObservationRegistry observations) {
        if (tracer == null || observations == null || hasSpanAccessor(registry)) {
            return new SpanContextPropagation(registry, null);
        }
        var accessor = new ObservationAwareSpanThreadLocalAccessor(observations, tracer);
        registry.registerThreadLocalAccessor(accessor);
        return new SpanContextPropagation(registry, accessor);
    }

    /** The registry is shared by the whole JVM: remove only what this context added, and only if it is still there. */
    @Override
    public void destroy() {
        if (registered != null
                && registry.getThreadLocalAccessors().stream().anyMatch(accessor -> accessor == registered)) {
            registry.removeThreadLocalAccessor(registered.key());
        }
    }

    private static boolean hasSpanAccessor(ContextRegistry registry) {
        return registry.getThreadLocalAccessors().stream()
                .anyMatch(accessor -> ObservationAwareSpanThreadLocalAccessor.KEY.equals(accessor.key()));
    }
}
