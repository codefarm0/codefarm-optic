package in.codefarm.optic.sample.payment;

import io.micrometer.observation.annotation.Observed;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Simulated external payment gateway: 50–900 ms latency and 5% timeouts (LLD §16). */
@Component
public class PaymentClient {

    private static final Logger log = LoggerFactory.getLogger(PaymentClient.class);
    private static final double TIMEOUT_RATE = 0.05;

    @Observed(name = "payment.gateway", contextualName = "PaymentClient.charge")
    public PaymentResult charge(PaymentRequest request) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        pause(Duration.ofMillis(random.nextLong(50, 901)));
        if (random.nextDouble() < TIMEOUT_RATE) {
            log.warn("Payment gateway timeout for order {}", request.orderId());
            throw new PaymentTimeoutException(request.orderId());
        }
        log.info("Charged {} for order {}", request.amount(), request.orderId());
        return new PaymentResult(UUID.randomUUID().toString(), request.orderId(), "CHARGED");
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling the payment gateway", e);
        }
    }
}
