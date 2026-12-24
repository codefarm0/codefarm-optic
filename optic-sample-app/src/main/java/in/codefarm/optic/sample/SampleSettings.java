package in.codefarm.optic.sample;

import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the sample. A service without an address is not called.
 *
 * @param paymentsUrl Address of the service that charges orders.
 * @param ledgerUrl Address of the service that books payments.
 * @param paymentTimeoutRate Share of simulated payments that time out, from 0 to 1.
 */
@ConfigurationProperties("sample")
public record SampleSettings(
        @Nullable URI paymentsUrl,
        @Nullable URI ledgerUrl,
        @DefaultValue("0.05") double paymentTimeoutRate) {}
