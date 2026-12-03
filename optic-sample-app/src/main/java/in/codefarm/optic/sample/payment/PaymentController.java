package in.codefarm.optic.sample.payment;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
class PaymentController {

    private final PaymentClient payments;

    PaymentController(PaymentClient payments) {
        this.payments = payments;
    }

    @PostMapping
    PaymentResult pay(@RequestBody PaymentRequest request) {
        return payments.charge(request);
    }
}
