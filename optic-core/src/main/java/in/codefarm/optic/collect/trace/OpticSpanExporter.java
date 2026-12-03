package in.codefarm.optic.collect.trace;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SpanSignal;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;

/**
 * Receives finished spans from the OpenTelemetry batch span processor, next to any OTLP exporter the application
 * configures (LLD §8.3). Dropping a span because the buffer is full is not an export failure.
 */
public final class OpticSpanExporter implements SpanExporter {

    private final SignalBuffer buffer;
    private final SpanMapper mapper;

    public OpticSpanExporter(SignalBuffer buffer, SpanMapper mapper) {
        this.buffer = buffer;
        this.mapper = mapper;
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> spans) {
        for (SpanData span : spans) {
            try {
                buffer.offer(new SpanSignal(mapper.map(span)));
            } catch (RuntimeException e) {
                // Boundary: a malformed span must never fail the batch or the host's other exporters.
            }
        }
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode flush() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode shutdown() {
        return CompletableResultCode.ofSuccess();
    }
}
