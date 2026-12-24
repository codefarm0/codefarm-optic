package in.codefarm.optic.sample.payment;

import in.codefarm.optic.sample.SampleSettings;
import in.codefarm.optic.sample.ledger.LedgerEntry;
import in.codefarm.optic.sample.ledger.RemoteLedger;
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

    private final RemoteLedger ledger;
    private final double timeoutRate;

    public PaymentClient(RemoteLedger ledger, SampleSettings settings) {
        this.ledger = ledger;
        this.timeoutRate = settings.paymentTimeoutRate();
    }

    @Observed(name = "payment.gateway", contextualName = "PaymentClient.charge")
    public PaymentResult charge(PaymentRequest request) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        pause(Duration.ofMillis(random.nextLong(50, 901)));
        if (random.nextDouble() < timeoutRate) {
            log.warn("Payment gateway timeout for order {}", request.orderId());
            throw new PaymentTimeoutException(request.orderId());
        }
        log.info("Charged {} for order {}", request.amount(), request.orderId());
        String paymentId = UUID.randomUUID().toString();
        ledger.book(new LedgerEntry(paymentId, request.amount()));
        return new PaymentResult(paymentId, request.orderId(), "CHARGED");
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
