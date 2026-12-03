package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.autoconfigure.logging.OpticLogbackInstaller;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.log.LogEventMapper;
import in.codefarm.optic.collect.log.OpticLogbackAppender;
import in.codefarm.optic.instance.InstanceIdentity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Log capture through a Logback appender (LLD §8.4). Log4j2 apps: capture is skipped with one INFO line. */
@AutoConfiguration(after = OpticCoreAutoConfiguration.class)
@ConditionalOnBean(SignalBuffer.class)
@ConditionalOnBooleanProperty(name = "optic.logs.enabled", matchIfMissing = true)
@ConditionalOnClass(name = "ch.qos.logback.classic.LoggerContext")
public final class OpticLoggingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    LogEventMapper opticLogEventMapper(InstanceIdentity identity, OpticProperties properties) {
        OpticProperties.Logs logs = properties.logs();
        return new LogEventMapper(identity, logs.mdcTraceIdKey(), logs.mdcSpanIdKey());
    }

    @Bean
    @ConditionalOnMissingBean
    OpticLogbackAppender opticLogbackAppender(SignalBuffer buffer, LogEventMapper mapper, OpticProperties properties) {
        return new OpticLogbackAppender(buffer, mapper, properties.logs().minLevel());
    }

    @Bean
    OpticLogbackInstaller opticLogbackInstaller(OpticLogbackAppender appender) {
        return new OpticLogbackInstaller(appender);
    }
}
