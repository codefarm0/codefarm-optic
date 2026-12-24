package in.codefarm.optic.sample.order;

import in.codefarm.optic.sample.payment.PaymentRequest;
import in.codefarm.optic.sample.payment.RemotePayments;
import in.codefarm.optic.sample.product.Product;
import in.codefarm.optic.sample.product.ProductCatalog;
import io.micrometer.observation.annotation.Observed;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private static final int MAX_ORDERS = 1_000;

    private final ProductCatalog catalog;
    private final RemotePayments payments;
    private final Map<String, Order> orders = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Order> eldest) {
            return size() > MAX_ORDERS;
        }
    };

    public OrderService(ProductCatalog catalog, RemotePayments payments) {
        this.catalog = catalog;
        this.payments = payments;
    }

    @Observed(name = "order.place", contextualName = "OrderService.place")
    public Order place(OrderRequest request) {
        if (request.quantity() < 1) {
            throw new IllegalArgumentException("quantity must be at least 1");
        }
        Product product = catalog.find(request.productId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown product " + request.productId()));
        var order = new Order(
                UUID.randomUUID().toString(),
                request.channel(),
                product.id(),
                request.quantity(),
                product.price().multiply(BigDecimal.valueOf(request.quantity())),
                Instant.now());
        payments.charge(new PaymentRequest(order.id(), order.total()));
        synchronized (orders) {
            orders.put(order.id(), order);
        }
        log.info("Placed order {} for {} x {} via {}", order.id(), order.quantity(), product.name(), order.channel());
        return order;
    }

    public int recentCount() {
        synchronized (orders) {
            return orders.size();
        }
    }

    public Optional<Order> find(String id) {
        synchronized (orders) {
            return Optional.ofNullable(orders.get(id));
        }
    }
}
