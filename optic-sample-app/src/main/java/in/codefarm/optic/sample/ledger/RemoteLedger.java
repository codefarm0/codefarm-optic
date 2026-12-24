package in.codefarm.optic.sample.ledger;

import in.codefarm.optic.sample.SampleSettings;
import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the ledger service, or does nothing if the sample runs as a single application. */
@Component
public class RemoteLedger {

    private final @Nullable URI service;
    private final RestClient client;

    // Boot's builder passes the trace on to the called service; RestClient.create() would not.
    public RemoteLedger(SampleSettings settings, RestClient.Builder builder) {
        this.service = settings.ledgerUrl();
        this.client = builder.build();
    }

    public void book(LedgerEntry entry) {
        if (service != null) {
            client.post()
                    .uri(service.resolve("/api/ledger"))
                    .body(entry)
                    .retrieve()
                    .toBodilessEntity();
        }
    }
}
