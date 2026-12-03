package in.codefarm.optic.sample.metrics;

import in.codefarm.optic.api.OpticMetrics;
import in.codefarm.optic.sample.order.OrderService;
import org.springframework.stereotype.Component;

/** Programmatic business metric example: a gauge registered through {@link OpticMetrics}. */
@Component
class SampleBusinessMetrics {

    SampleBusinessMetrics(OpticMetrics metrics, OrderService orders) {
        metrics.gauge("orders.recent", orders, OrderService::recentCount);
    }
}
