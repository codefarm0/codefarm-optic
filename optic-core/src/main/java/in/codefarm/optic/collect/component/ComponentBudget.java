package in.codefarm.optic.collect.component;

import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.context.ImplicitContextKeyed;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/**
 * Limits how many component spans one trace may record. Travels in the OpenTelemetry {@link Context} and is spent when
 * a call starts, so callers are always recorded before their callees and the tree stays connected (LLD §19.4).
 */
final class ComponentBudget implements ImplicitContextKeyed {

    private static final ContextKey<ComponentBudget> KEY = ContextKey.named("optic-component-budget");

    private final int limit;
    private final AtomicInteger calls = new AtomicInteger();

    ComponentBudget(int limit) {
        this.limit = limit;
    }

    static @Nullable ComponentBudget current() {
        return Context.current().get(KEY);
    }

    boolean tryAcquire() {
        return calls.incrementAndGet() <= limit;
    }

    int dropped() {
        return Math.max(0, calls.get() - limit);
    }

    @Override
    public Context storeInContext(Context context) {
        return context.with(KEY, this);
    }
}
