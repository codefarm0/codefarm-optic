package in.codefarm.optic.collect.remote;

import in.codefarm.optic.collect.buffer.FlushBatch;
import in.codefarm.optic.histogram.HistogramBuckets;
import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.model.SpanRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;

/** Model to wire. */
final class WireWriter {

    private final String sender;
    private final @Nullable String opticVersion;
    private final Duration resolution;

    WireWriter(String sender, @Nullable String opticVersion, Duration resolution) {
        this.sender = sender;
        this.opticVersion = opticVersion;
        this.resolution = resolution;
    }

    WireBatch write(FlushBatch batch, long sequence) {
        InstanceId id = batch.instance().id();
        var instance = new WireBatch.Instance(
                id.application(),
                id.host(),
                id.port(),
                id.startedAt().toEpochMilli(),
                batch.instance().version(),
                opticVersion,
                resolution.toMillis());
        return new WireBatch(
                sender,
                sequence,
                instance,
                batch.http().stream().map(WireWriter::http).toList(),
                batch.business().stream().map(WireWriter::business).toList(),
                batch.spans().stream().map(WireWriter::span).toList(),
                batch.logs().stream().map(WireWriter::log).toList());
    }

    private static WireBatch.Http http(HttpBucket bucket) {
        return new WireBatch.Http(
                bucket.endpoint().method(),
                bucket.endpoint().route(),
                bucket.bucketStart().toEpochMilli(),
                bucket.count(),
                bucket.clientErrors(),
                bucket.serverErrors(),
                bucket.exceptions(),
                histogram(bucket.latency()));
    }

    private static WireBatch.Business business(BusinessSample sample) {
        return new WireBatch.Business(
                sample.name(),
                sample.type().name(),
                sample.tags(),
                sample.bucketStart().toEpochMilli(),
                sample.value(),
                sample.timing() == null ? null : histogram(sample.timing()));
    }

    private static WireBatch.Span span(SpanRecord span) {
        return new WireBatch.Span(
                span.traceId(),
                span.spanId(),
                span.parentSpanId(),
                span.name(),
                span.kind().name(),
                epochNanos(span.start()),
                span.duration().toNanos(),
                span.status().name(),
                span.errorType(),
                span.errorMessage(),
                span.attributes());
    }

    private static WireBatch.Log log(LogRecord log) {
        return new WireBatch.Log(
                epochNanos(log.timestamp()),
                log.level().name(),
                log.logger(),
                log.thread(),
                log.message(),
                log.traceId(),
                log.spanId(),
                log.errorType(),
                log.stackTraceHead());
    }

    private static WireBatch.Histogram histogram(LatencyHistogram histogram) {
        long[] pairs = LongStream.range(0, HistogramBuckets.COUNT)
                .filter(index -> histogram.countAt((int) index) > 0)
                .flatMap(index -> LongStream.of(index, histogram.countAt((int) index)))
                .toArray();
        return new WireBatch.Histogram(pairs, histogram.sumMicros(), histogram.maxMicros());
    }

    private static long epochNanos(Instant instant) {
        return Math.addExact(Math.multiplyExact(instant.getEpochSecond(), 1_000_000_000L), instant.getNano());
    }
}
