package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.autoconfigure.ui.OnSecuredUiAccessCondition;
import in.codefarm.optic.autoconfigure.ui.OnUiAccessEnabledCondition;
import in.codefarm.optic.autoconfigure.ui.OpticLocalhostAccessFilter;
import in.codefarm.optic.autoconfigure.ui.OpticUiWebMvcConfigurer;
import in.codefarm.optic.collect.remote.WireFormat;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.query.ConfigReportSource;
import in.codefarm.optic.query.EndpointQuery;
import in.codefarm.optic.query.InstanceQuery;
import in.codefarm.optic.query.LogQuery;
import in.codefarm.optic.query.OverviewQuery;
import in.codefarm.optic.query.ServiceMapQuery;
import in.codefarm.optic.query.ServiceQuery;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.ui.view.UiSettings;
import in.codefarm.optic.ui.web.BusinessController;
import in.codefarm.optic.ui.web.ConfigController;
import in.codefarm.optic.ui.web.EndpointsController;
import in.codefarm.optic.ui.web.InstancesController;
import in.codefarm.optic.ui.web.LogsController;
import in.codefarm.optic.ui.web.OpticModelAdvice;
import in.codefarm.optic.ui.web.OverviewController;
import in.codefarm.optic.ui.web.SeriesApiController;
import in.codefarm.optic.ui.web.ServiceMapController;
import in.codefarm.optic.ui.web.ServicesController;
import in.codefarm.optic.ui.web.TracesController;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** Built-in UI at {@code optic.ui.path} (LLD §10, §11). */
// Ordered after Boot's security auto-configurations on purpose: Boot creates its default SecurityFilterChain only
// when no chain bean exists yet. Registering Optic's chain first would switch the host's default security off.
@AutoConfiguration(
        after = OpticCoreAutoConfiguration.class,
        afterName = {
            "org.springframework.boot.thymeleaf.autoconfigure.ThymeleafAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration"
        })
@ConditionalOnBean(OverviewQuery.class)
@ConditionalOnBooleanProperty(name = "optic.ui.enabled", matchIfMissing = true)
@Conditional(OnUiAccessEnabledCondition.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(
        name = {
            "in.codefarm.optic.ui.web.OverviewController",
            "org.thymeleaf.spring6.SpringTemplateEngine",
            "org.springframework.web.servlet.config.annotation.WebMvcConfigurer"
        })
public final class OpticUiAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OpticUiAutoConfiguration.class);
    private static final Clock CLOCK = Clock.systemUTC();

    @Bean
    UiSettings opticUiSettings(OpticProperties properties, InstanceIdentity identity) {
        // Restart-scoped version: a new deployment always gets fresh assets, a running one stays cacheable.
        String assetVersion = Long.toString(identity.current().startedAt().toEpochMilli(), Character.MAX_RADIX);
        return new UiSettings(properties.ui().path(), identity.current().application(), assetVersion);
    }

    @Bean
    OpticUiWebMvcConfigurer opticUiWebMvcConfigurer(OpticProperties properties) {
        return new OpticUiWebMvcConfigurer(properties.ui().path());
    }

    @Bean
    OpticModelAdvice opticModelAdvice(UiSettings settings, InstanceQuery instances) {
        return new OpticModelAdvice(settings, instances, CLOCK);
    }

    @Bean
    OverviewController opticOverviewController(OverviewQuery overview, BusinessMetricQuery business) {
        return new OverviewController(overview, business);
    }

    @Bean
    BusinessController opticBusinessController(BusinessMetricQuery business) {
        return new BusinessController(business);
    }

    @Bean
    EndpointsController opticEndpointsController(EndpointQuery endpoints) {
        return new EndpointsController(endpoints);
    }

    @Bean
    TracesController opticTracesController(TraceQuery traces) {
        return new TracesController(traces, CLOCK);
    }

    @Bean
    LogsController opticLogsController(LogQuery logs) {
        return new LogsController(logs);
    }

    @Bean
    InstancesController opticInstancesController(InstanceQuery instances) {
        return new InstancesController(instances, CLOCK);
    }

    @Bean
    ServicesController opticServicesController(ServiceQuery services) {
        return new ServicesController(services);
    }

    @Bean
    ServiceMapController opticServiceMapController(ServiceMapQuery serviceMap) {
        return new ServiceMapController(serviceMap);
    }

    @Bean
    ConfigController opticConfigController(ConfigReportSource config) {
        return new ConfigController(config);
    }

    @Bean
    SeriesApiController opticSeriesApiController(
            OverviewQuery overview, EndpointQuery endpoints, BusinessMetricQuery business) {
        return new SeriesApiController(overview, endpoints, business);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "optic.ui.access", havingValue = "LOCALHOST", matchIfMissing = true)
    @ConditionalOnMissingClass("org.springframework.security.web.SecurityFilterChain")
    static final class LocalhostAccessConfiguration {

        @Bean
        FilterRegistrationBean<OpticLocalhostAccessFilter> opticLocalhostAccessFilter(OpticProperties properties) {
            String path = properties.ui().path();
            var registration = new FilterRegistrationBean<>(new OpticLocalhostAccessFilter(path + WireFormat.PATH));
            registration.addUrlPatterns(path, path + "/*");
            registration.setName("opticLocalhostAccessFilter");
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
            return registration;
        }
    }

    /**
     * {@code ROLE}, and {@code LOCALHOST} when Spring Security is present: Optic's own chain for its path requiring
     * {@code optic.ui.role} (LLD §11). An application chain with higher precedence for the same path wins.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.security.web.SecurityFilterChain")
    @Conditional(OnSecuredUiAccessCondition.class)
    static final class SecurityConfiguration {

        @Bean
        @Order(Ordered.HIGHEST_PRECEDENCE + 10)
        SecurityFilterChain opticSecurityFilterChain(HttpSecurity http, OpticProperties properties) throws Exception {
            String path = properties.ui().path();
            String role = properties.ui().role();
            return http.securityMatcher(path, path + "/**")
                    .authorizeHttpRequests(requests -> requests.anyRequest().hasRole(role))
                    .httpBasic(Customizer.withDefaults())
                    .build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingClass("org.springframework.security.web.SecurityFilterChain")
    @ConditionalOnProperty(name = "optic.ui.access", havingValue = "ROLE")
    static final class RoleWithoutSecurityConfiguration {

        RoleWithoutSecurityConfiguration() {
            throw new IllegalStateException(
                    "optic.ui.access=ROLE requires Spring Security: add spring-boot-starter-security or choose"
                            + " LOCALHOST, ANY or DISABLED");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "optic.ui.access", havingValue = "ANY")
    static final class OpenAccessConfiguration {

        OpenAccessConfiguration() {
            log.warn("Optic UI is open to all clients (optic.ui.access=ANY)");
        }
    }
}
