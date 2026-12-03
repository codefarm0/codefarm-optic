package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.autoconfigure.http.OpticHttpObservationHandler;
import in.codefarm.optic.autoconfigure.http.OpticObservationPredicate;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.http.HttpRecorder;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/** HTTP RED metrics from Spring MVC server observations (servlet only, LLD §12.2). */
@AutoConfiguration(
        after = OpticCoreAutoConfiguration.class,
        afterName = "org.springframework.boot.micrometer.observation.autoconfigure.ObservationAutoConfiguration")
@ConditionalOnBean(SignalBuffer.class)
@ConditionalOnBooleanProperty(name = "optic.http.enabled", matchIfMissing = true)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(
        name = {
            "org.springframework.http.server.observation.ServerRequestObservationContext",
            "jakarta.servlet.http.HttpServletRequest"
        })
public final class OpticHttpAutoConfiguration {

    static final String DEFAULT_ACTUATOR_BASE_PATH = "/actuator";

    @Bean
    @ConditionalOnMissingBean
    HttpRecorder opticHttpRecorder(SignalBuffer buffer) {
        return new HttpRecorder(buffer);
    }

    @Bean
    @ConditionalOnMissingBean
    OpticHttpObservationHandler opticHttpObservationHandler(HttpRecorder recorder) {
        return new OpticHttpObservationHandler(recorder);
    }

    @Bean
    @ConditionalOnMissingBean
    OpticObservationPredicate opticObservationPredicate(OpticProperties properties, Environment environment) {
        List<String> excluded = new ArrayList<>();
        excluded.add(properties.ui().path());
        if (properties.http().excludeActuator()) {
            excluded.add(environment.getProperty("management.endpoints.web.base-path", DEFAULT_ACTUATOR_BASE_PATH));
        }
        return new OpticObservationPredicate(excluded);
    }
}
