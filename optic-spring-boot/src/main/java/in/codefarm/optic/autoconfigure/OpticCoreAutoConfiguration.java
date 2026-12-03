package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.FlushHook;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.collect.buffer.SignalStores;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.query.EndpointQuery;
import in.codefarm.optic.query.InstanceQuery;
import in.codefarm.optic.query.LogQuery;
import in.codefarm.optic.query.OverviewQuery;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.store.memory.InMemoryInstanceRegistry;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.store.spi.InstanceRegistry;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Stores, signal buffer, flusher and instance identity (LLD §4.2). */
// The MeterRegistry is resolved lazily (ObjectProvider), so no ordering against Boot's metrics auto-configuration.
@AutoConfiguration
@ConditionalOnBooleanProperty(name = "optic.enabled", matchIfMissing = true)
@EnableConfigurationProperties(OpticProperties.class)
public final class OpticCoreAutoConfiguration {

    // DECISION: no Clock bean, so Optic never clashes with a Clock the host application defines.
    private static final Clock CLOCK = Clock.systemUTC();

    @Bean
    @ConditionalOnMissingBean
    InstanceIdentity opticInstanceIdentity(Environment environment, ObjectProvider<BuildProperties> buildProperties) {
        String application = environment.getProperty("spring.application.name", "application");
        BuildProperties build = buildProperties.getIfAvailable();
        Instant startedAt =
                Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime());
        return new InstanceIdentity(application, build == null ? null : build.getVersion(), startedAt);
    }

    @Bean
    @ConditionalOnMissingBean
    MetricStore opticMetricStore(OpticProperties properties) {
        OpticProperties.Metrics metrics = properties.metrics();
        return new InMemoryMetricStore(CLOCK, metrics.resolution(), metrics.retention(), metrics.maxSeries());
    }

    @Bean
    @ConditionalOnMissingBean
    TraceStore opticTraceStore(OpticProperties properties) {
        OpticProperties.Traces traces = properties.traces();
        var limits = new InMemoryTraceStore.Limits(
                traces.maxTraces(),
                traces.maxSpansPerTrace(),
                traces.keepErrors(),
                traces.keepSlowest(),
                properties.metrics().retention());
        return new InMemoryTraceStore(CLOCK, limits);
    }

    @Bean
    @ConditionalOnMissingBean
    LogStore opticLogStore(OpticProperties properties) {
        return new InMemoryLogStore(properties.logs().bufferSize());
    }

    @Bean
    @ConditionalOnMissingBean
    InstanceRegistry opticInstanceRegistry() {
        return new InMemoryInstanceRegistry(CLOCK);
    }

    @Bean
    @ConditionalOnMissingBean
    SignalBuffer opticSignalBuffer(OpticProperties properties) {
        OpticProperties.Buffer buffer = properties.buffer();
        return new SignalBuffer(buffer.httpCapacity(), buffer.spanCapacity(), buffer.logCapacity());
    }

    @Bean
    @ConditionalOnMissingBean
    SignalFlusher opticSignalFlusher(
            SignalBuffer buffer,
            MetricStore metricStore,
            TraceStore traceStore,
            LogStore logStore,
            InstanceRegistry instanceRegistry,
            InstanceIdentity identity,
            OpticProperties properties,
            ObjectProvider<FlushHook> hooks,
            ObjectProvider<MeterRegistry> meterRegistry) {
        return new SignalFlusher(
                buffer,
                new SignalStores(metricStore, traceStore, logStore, instanceRegistry),
                identity,
                CLOCK,
                new SignalFlusher.Settings(
                        properties.flushInterval(), properties.metrics().resolution()),
                hooks.orderedStream().toList(),
                meterRegistry.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Bean
    OpticFlusherLifecycle opticFlusherLifecycle(SignalFlusher flusher) {
        return new OpticFlusherLifecycle(flusher);
    }

    @Bean
    OpticSelfMetrics opticSelfMetrics(
            SignalBuffer buffer, MetricStore metricStore, TraceStore traceStore, LogStore logStore) {
        return new OpticSelfMetrics(buffer, metricStore, traceStore, logStore);
    }

    @Bean
    @ConditionalOnMissingBean
    OverviewQuery opticOverviewQuery(MetricStore metricStore, InstanceRegistry instanceRegistry) {
        return new OverviewQuery(metricStore, instanceRegistry);
    }

    @Bean
    @ConditionalOnMissingBean
    EndpointQuery opticEndpointQuery(MetricStore metricStore, TraceStore traceStore) {
        return new EndpointQuery(metricStore, traceStore);
    }

    @Bean
    @ConditionalOnMissingBean
    TraceQuery opticTraceQuery(TraceStore traceStore, LogStore logStore) {
        return new TraceQuery(traceStore, logStore);
    }

    @Bean
    @ConditionalOnMissingBean
    LogQuery opticLogQuery(LogStore logStore) {
        return new LogQuery(logStore);
    }

    @Bean
    @ConditionalOnMissingBean
    BusinessMetricQuery opticBusinessMetricQuery(MetricStore metricStore) {
        return new BusinessMetricQuery(metricStore);
    }

    @Bean
    @ConditionalOnMissingBean
    InstanceQuery opticInstanceQuery(InstanceRegistry instanceRegistry) {
        return new InstanceQuery(instanceRegistry, CLOCK);
    }

    @Bean
    @ConditionalOnMissingBean
    OpticStatusReporter opticStatusReporter(
            OpticProperties properties, ApplicationContext context, InstanceIdentity identity) {
        return new OpticStatusReporter(properties, context, identity);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(WebServerInitializedEvent.class)
    static final class WebServerPortConfiguration {

        @Bean
        ApplicationListener<WebServerInitializedEvent> opticInstancePortListener(InstanceIdentity identity) {
            return event -> identity.updatePort(event.getWebServer().getPort());
        }
    }
}
