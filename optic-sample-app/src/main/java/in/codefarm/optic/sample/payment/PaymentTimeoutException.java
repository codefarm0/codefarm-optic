package in.codefarm.optic.sample.payment;

public class PaymentTimeoutException extends RuntimeException {

    public PaymentTimeoutException(String orderId) {
        super("Payment gateway timed out for order " + orderId);
    }
}
