package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.autoconfigure.ingest.IngestMetrics;
import in.codefarm.optic.autoconfigure.ingest.OpticIngestController;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.remote.BatchReader;
import in.codefarm.optic.collect.remote.IngestQueue;
import in.codefarm.optic.collect.remote.WireFormat;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/** Takes data from services whose {@code optic.url} points here (LLD §20.5). Independent of the UI. */
// After Boot's security auto-configurations for the same reason as OpticUiAutoConfiguration.
@AutoConfiguration(
        after = OpticCoreAutoConfiguration.class,
        afterName = {
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration"
        })
@ConditionalOnBean(SignalBuffer.class)
@Conditional(OnReceiverCondition.class)
@ConditionalOnBooleanProperty(name = "optic.ingest.enabled", matchIfMissing = true)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(name = "org.springframework.web.servlet.config.annotation.WebMvcConfigurer")
public final class OpticIngestAutoConfiguration {

    @Bean
    IngestQueue opticIngestQueue() {
        return new IngestQueue();
    }

    @Bean
    IngestMetrics opticIngestMetrics() {
        return new IngestMetrics();
    }

    @Bean
    OpticIngestController opticIngestController(OpticProperties properties, IngestQueue queue, IngestMetrics metrics) {
        var reader = new BatchReader(
                Clock.systemUTC(),
                properties.metrics().resolution(),
                properties.metrics().retention());
        return new OpticIngestController(properties.token(), reader, queue, metrics);
    }

    /** Services have no session and no login; the controller decides who may send (LLD §20.6). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.security.web.SecurityFilterChain")
    static final class SecurityConfiguration {

        @Bean
        @Order(Ordered.HIGHEST_PRECEDENCE + 9)
        SecurityFilterChain opticIngestSecurityFilterChain(HttpSecurity http, OpticProperties properties)
                throws Exception {
            return http.securityMatcher(properties.ui().path() + WireFormat.PATH)
                    .csrf(AbstractHttpConfigurer::disable)
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .build();
        }
    }
}
