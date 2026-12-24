package in.codefarm.optic.sample.ledger;

import java.math.BigDecimal;

public record LedgerEntry(String paymentId, BigDecimal amount) {}
