package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.BatchSource;
import in.codefarm.optic.collect.buffer.SampleSource;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.collect.buffer.SignalSink;
import in.codefarm.optic.collect.buffer.SignalStores;
import in.codefarm.optic.collect.buffer.StoreSink;
import in.codefarm.optic.collect.remote.RemoteSink;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.query.EndpointQuery;
import in.codefarm.optic.query.InstanceQuery;
import in.codefarm.optic.query.LogQuery;
import in.codefarm.optic.query.OverviewQuery;
import in.codefarm.optic.query.ServiceMapQuery;
import in.codefarm.optic.query.ServiceQuery;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.store.memory.InMemoryConnectionStore;
import in.codefarm.optic.store.memory.InMemoryInstanceRegistry;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import in.codefarm.optic.store.memory.InMemoryMetricStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.store.spi.ConnectionStore;
import in.codefarm.optic.store.spi.InstanceRegistry;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceStore;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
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
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Signal buffer, flusher and instance identity, plus stores or the connection to another Optic (LLD §4.2, §20.3). */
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
    SignalBuffer opticSignalBuffer(OpticProperties properties) {
        OpticProperties.Buffer buffer = properties.buffer();
        return new SignalBuffer(buffer.httpCapacity(), buffer.spanCapacity(), buffer.logCapacity());
    }

    @Bean
    @ConditionalOnMissingBean
    SignalFlusher opticSignalFlusher(
            SignalBuffer buffer,
            SignalSink sink,
            InstanceIdentity identity,
            OpticProperties properties,
            ObjectProvider<SampleSource> samplers,
            ObjectProvider<MeterRegistry> meterRegistry) {
        return new SignalFlusher(
                buffer,
                sink,
                identity,
                CLOCK,
                new SignalFlusher.Settings(
                        properties.flushInterval(), properties.metrics().resolution()),
                samplers.orderedStream().toList(),
                meterRegistry.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Bean
    OpticFlusherLifecycle opticFlusherLifecycle(SignalFlusher flusher) {
        return new OpticFlusherLifecycle(flusher);
    }

    @Bean
    OpticSelfMetrics opticSelfMetrics(SignalBuffer buffer) {
        return new OpticSelfMetrics(buffer);
    }

    @Bean
    @ConditionalOnMissingBean
    OpticStatusReporter opticStatusReporter(
            OpticProperties properties, ApplicationContext context, InstanceIdentity identity) {
        return new OpticStatusReporter(properties, context, identity);
    }

    /** Keeps the data here: stores and everything that reads them. */
    @Configuration(proxyBeanMethods = false)
    @Conditional(OnReceiverCondition.class)
    static final class ReceiverConfiguration {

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
        ConnectionStore opticConnectionStore(OpticProperties properties) {
            OpticProperties.Metrics metrics = properties.metrics();
            return new InMemoryConnectionStore(
                    CLOCK, metrics.resolution(), metrics.retention(), metrics.maxConnections());
        }

        @Bean
        @ConditionalOnMissingBean
        LogStore opticLogStore(OpticProperties properties) {
            return new InMemoryLogStore(properties.logs().bufferSize());
        }

        @Bean
        @ConditionalOnMissingBean
        InstanceRegistry opticInstanceRegistry(OpticProperties properties) {
            return new InMemoryInstanceRegistry(CLOCK, properties.metrics().retention());
        }

        @Bean
        @ConditionalOnMissingBean
        SignalSink opticStoreSink(
                MetricStore metricStore,
                TraceStore traceStore,
                ConnectionStore connectionStore,
                LogStore logStore,
                InstanceRegistry instanceRegistry,
                ObjectProvider<BatchSource> received,
                ObjectProvider<MeterRegistry> meterRegistry) {
            return new StoreSink(
                    new SignalStores(metricStore, traceStore, connectionStore, logStore, instanceRegistry),
                    received.orderedStream().toList(),
                    meterRegistry.getIfAvailable(SimpleMeterRegistry::new));
        }

        @Bean
        OpticStoreMetrics opticStoreMetrics(
                MetricStore metricStore, TraceStore traceStore, ConnectionStore connectionStore, LogStore logStore) {
            return new OpticStoreMetrics(metricStore, traceStore, connectionStore, logStore);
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
        ServiceQuery opticServiceQuery(MetricStore metricStore, InstanceRegistry instanceRegistry) {
            return new ServiceQuery(metricStore, instanceRegistry, CLOCK);
        }

        @Bean
        @ConditionalOnMissingBean
        ServiceMapQuery opticServiceMapQuery(
                ConnectionStore connectionStore, InstanceRegistry instanceRegistry, TraceStore traceStore) {
            return new ServiceMapQuery(connectionStore, instanceRegistry, traceStore);
        }
    }

    /** Sends the data to the Optic at {@code optic.url}: no stores, no queries and so no UI (LLD §20.3). */
    @Configuration(proxyBeanMethods = false)
    @Conditional(OnSenderCondition.class)
    static final class SenderConfiguration {

        @Bean
        RemoteSink opticRemoteSink(OpticProperties properties) {
            return new RemoteSink(
                    new RemoteSink.Settings(
                            Objects.requireNonNull(properties.url(), "optic.url"),
                            properties.token(),
                            RemoteSink.class.getPackage().getImplementationVersion(),
                            properties.metrics().resolution()),
                    CLOCK);
        }

        @Bean
        MeterBinder opticRemoteMetrics(RemoteSink sink, SignalFlusher flusher) {
            return registry -> {
                FunctionCounter.builder("optic.remote.sent", sink, RemoteSink::sent)
                        .description("Records accepted by the receiving Optic")
                        .tag(SignalFlusher.INTERNAL_TAG, "true")
                        .register(registry);
                FunctionCounter.builder("optic.remote.failures", sink, RemoteSink::failures)
                        .description("Failed requests to the receiving Optic")
                        .tag(SignalFlusher.INTERNAL_TAG, "true")
                        .register(registry);
                FunctionCounter.builder("optic.remote.dropped", sink, s -> s.dropped() + flusher.expiredBuckets())
                        .description("Records refused by the receiving Optic or given up while it was away")
                        .tag(SignalFlusher.INTERNAL_TAG, "true")
                        .register(registry);
            };
        }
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
