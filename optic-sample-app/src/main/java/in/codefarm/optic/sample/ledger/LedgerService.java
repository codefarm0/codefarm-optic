package in.codefarm.optic.sample.ledger;

import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private BigDecimal balance = BigDecimal.ZERO;

    public synchronized BigDecimal book(LedgerEntry entry) {
        balance = balance.add(entry.amount());
        log.info("Booked {} for payment {}", entry.amount(), entry.paymentId());
        return balance;
    }
}
