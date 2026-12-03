package in.codefarm.optic.api;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import java.util.function.ToDoubleFunction;

/**
 * Programmatic business metrics (LLD §8.5c). Every meter is a regular Micrometer meter in the application's
 * {@code MeterRegistry}, tagged {@value #BUSINESS_TAG}{@code =true}, so it also reaches Prometheus or OTLP when the
 * application exports those.
 *
 * <pre>{@code
 * opticMetrics.counter("orders.placed", "channel", "web").increment();
 * opticMetrics.timer("payment.duration").record(() -> gateway.charge(order));
 * opticMetrics.gauge("cart.open", carts, Carts::openCount);
 * }</pre>
 */
public interface OpticMetrics {

    /** Tag that marks a Micrometer meter as a business metric. */
    String BUSINESS_TAG = "optic.business";

    /**
     * Gets or creates a business counter.
     *
     * @param name metric name, e.g. {@code orders.placed}
     * @param tags alternating tag keys and values
     * @return the counter
     */
    Counter counter(String name, String... tags);

    /**
     * Gets or creates a business timer.
     *
     * @param name metric name, e.g. {@code payment.duration}
     * @param tags alternating tag keys and values
     * @return the timer
     */
    Timer timer(String name, String... tags);

    /**
     * Registers a business gauge. Optic keeps a strong reference to {@code target}.
     *
     * @param name metric name
     * @param target object the value is read from
     * @param value function reading the current value
     * @param tags alternating tag keys and values
     * @param <T> type of the target
     */
    <T> void gauge(String name, T target, ToDoubleFunction<T> value, String... tags);
}
