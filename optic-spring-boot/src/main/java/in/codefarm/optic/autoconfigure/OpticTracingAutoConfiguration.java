package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.trace.OpticSpanExporter;
import in.codefarm.optic.collect.trace.SpanMapper;
import in.codefarm.optic.instance.InstanceIdentity;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Captures finished spans. Boot's OpenTelemetry tracing auto-configuration adds every {@code SpanExporter} bean to
 * its batch span processor (verified for Boot 4.2), so Optic's exporter runs next to any OTLP exporter.
 */
// DECISION: no ordering against Boot's OpenTelemetryTracingAutoConfiguration. It collects exporters through an
// ObjectProvider when its span processor is created, after all bean definitions exist; ordering it before Optic
// creates an auto-configuration cycle via the meter registry auto-configurations.
@AutoConfiguration(after = OpticCoreAutoConfiguration.class)
@ConditionalOnBean(SignalBuffer.class)
@ConditionalOnBooleanProperty(name = "optic.traces.enabled", matchIfMissing = true)
@ConditionalOnClass(name = "io.opentelemetry.sdk.trace.export.SpanExporter")
public final class OpticTracingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    SpanMapper opticSpanMapper(InstanceIdentity identity, OpticProperties properties) {
        return new SpanMapper(identity, Pattern.compile(properties.redact().attributePatterns()));
    }

    @Bean
    @ConditionalOnMissingBean
    OpticSpanExporter opticSpanExporter(SignalBuffer buffer, SpanMapper mapper) {
        return new OpticSpanExporter(buffer, mapper);
    }
}
