package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.store.spi.ConnectionStore;
import in.codefarm.optic.store.spi.InstanceRegistry;
import in.codefarm.optic.store.spi.LogStore;
import in.codefarm.optic.store.spi.MetricStore;
import in.codefarm.optic.store.spi.TraceStore;

/** The stores the flusher writes to. */
public record SignalStores(
        MetricStore metrics,
        TraceStore traces,
        ConnectionStore connections,
        LogStore logs,
        InstanceRegistry instances) {}
