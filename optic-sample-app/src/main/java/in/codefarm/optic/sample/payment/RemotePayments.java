package in.codefarm.optic.sample.payment;

import in.codefarm.optic.sample.SampleSettings;
import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the payments service, or does nothing if the sample runs as a single application. */
@Component
public class RemotePayments {

    private final @Nullable URI service;
    private final RestClient client;

    // Boot's builder passes the trace on to the called service; RestClient.create() would not.
    public RemotePayments(SampleSettings settings, RestClient.Builder builder) {
        this.service = settings.paymentsUrl();
        this.client = builder.build();
    }

    public void charge(PaymentRequest payment) {
        if (service != null) {
            client.post()
                    .uri(service.resolve("/api/payments"))
                    .body(payment)
                    .retrieve()
                    .toBodilessEntity();
        }
    }
}
