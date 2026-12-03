package in.codefarm.optic.sample.payment;

import java.math.BigDecimal;

public record PaymentRequest(String orderId, BigDecimal amount) {}
