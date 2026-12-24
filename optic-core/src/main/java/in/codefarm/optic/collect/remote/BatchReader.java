package in.codefarm.optic.collect.remote;

import in.codefarm.optic.collect.buffer.FlushBatch;
import in.codefarm.optic.histogram.HistogramBuckets;
import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Reads batches sent by other instances and trusts none of their values (LLD §20.5): the limits collectors apply are
 * applied again, and records with invalid ids, values or times are left out and counted.
 */
public final class BatchReader {

    private static final Duration MAX_FUTURE = Duration.ofMinutes(5);
    private static final Pattern TRACE_ID = Pattern.compile("[0-9a-f]{16}([0-9a-f]{16})?");
    private static final Pattern SPAN_ID = Pattern.compile("[0-9a-f]{16}");
    private static final int MAX_NAME = 512;
    private static final int MAX_STACK_TRACE = 16_384;
    private static final int MAX_EXCEPTION_TYPES = 100;

    private final Clock clock;
    private final Duration resolution;
    private final Duration retention;

    /**
     * Creates a reader for the settings of the receiving Optic.
     *
     * @param clock receiver's clock
     * @param resolution size of its HTTP buckets
     * @param retention how long it keeps data
     */
    public BatchReader(Clock clock, Duration resolution, Duration retention) {
        this.clock = clock;
        this.resolution = resolution;
        this.retention = retention;
    }

    public ReceivedBatch read(InputStream body) throws IOException, BatchRefusedException {
        byte[] json = WireFormat.gunzip(body);
        WireBatch wire = WireFormat.fromJson(json);
        int records = size(wire.http()) + size(wire.business()) + size(wire.spans()) + size(wire.logs());
        if (records > WireFormat.MAX_RECORDS) {
            throw BatchRefusedException.tooLarge("more than " + WireFormat.MAX_RECORDS + " records");
        }
        if (wire.sender() == null || wire.sender().isBlank() || wire.sender().length() > MAX_NAME) {
            throw BatchRefusedException.malformed("sender is missing or too long");
        }
        Instant now = clock.instant();
        InstanceInfo instance = instance(wire.instance(), now);
        var limits = new Times(now.minus(retention), now.plus(MAX_FUTURE));
        InstanceId id = instance.id();
        var batch = new FlushBatch(
                instance,
                valid(wire.http(), http -> http(http, id, limits)),
                valid(wire.business(), sample -> business(sample, id, limits)),
                valid(wire.spans(), span -> span(span, id, limits)),
                valid(wire.logs(), log -> log(log, id, limits)));
        return new ReceivedBatch(wire.sender(), wire.sequence(), batch, records - batch.size(), json.length);
    }

    private static InstanceInfo instance(WireBatch.@Nullable Instance wire, Instant now) throws BatchRefusedException {
        if (wire == null
                || wire.application() == null
                || wire.application().isBlank()
                || wire.host() == null
                || wire.host().isBlank()
                || wire.port() < -1
                || wire.port() > 65_535) {
            throw BatchRefusedException.malformed("instance is incomplete");
        }
        var id = new InstanceId(
                cut(wire.application(), MAX_NAME),
                cut(wire.host(), MAX_NAME),
                wire.port(),
                Instant.ofEpochMilli(wire.startedAtMillis()));
        // The receiver's clock: a sender with a wrong clock would otherwise look dead, or never die.
        return new InstanceInfo(
                id,
                cutOrNull(wire.version(), MAX_NAME),
                now,
                new InstanceInfo.Remote(
                        cutOrNull(wire.opticVersion(), MAX_NAME), Duration.ofMillis(wire.resolutionMillis())));
    }

    private static <W, M> List<M> valid(@Nullable List<@Nullable W> records, Function<W, M> toModel) {
        List<M> valid = new ArrayList<>();
        for (W record : records == null ? List.<@Nullable W>of() : records) {
            if (record == null) {
                continue;
            }
            try {
                valid.add(toModel.apply(record));
            } catch (IllegalArgumentException | NullPointerException | ArithmeticException e) {
                // The model refuses missing and impossible values. One bad record must not cost the whole batch; the
                // caller counts it.
                continue;
            }
        }
        return valid;
    }

    private HttpBucket http(WireBatch.Http wire, InstanceId instance, Times times) {
        return new HttpBucket(
                instance,
                new EndpointKey(cut(required(wire.method()), 32), cut(required(wire.route()), MAX_NAME)),
                bucketStart(wire.startMillis(), times),
                wire.count(),
                wire.clientErrors(),
                wire.serverErrors(),
                limited(wire.exceptions(), MAX_EXCEPTION_TYPES, Function.identity()),
                histogram(required(wire.latency())));
    }

    private BusinessSample business(WireBatch.Business wire, InstanceId instance, Times times) {
        return new BusinessSample(
                instance,
                cut(required(wire.name()), MAX_NAME),
                BusinessMetricType.valueOf(required(wire.type())),
                limited(wire.tags(), SpanRecord.MAX_ATTRIBUTES, BatchReader::attributeValue),
                bucketStart(wire.startMillis(), times),
                wire.value(),
                wire.timing() == null ? null : histogram(wire.timing()));
    }

    private static SpanRecord span(WireBatch.Span wire, InstanceId instance, Times times) {
        if (wire.durationNanos() < 0) {
            throw new IllegalArgumentException("Negative duration");
        }
        return new SpanRecord(
                matching(TRACE_ID, required(wire.traceId())),
                matching(SPAN_ID, required(wire.spanId())),
                wire.parentSpanId() == null ? null : matching(SPAN_ID, wire.parentSpanId()),
                cut(required(wire.name()), MAX_NAME),
                SpanKind.valueOf(required(wire.kind())),
                instance,
                times.check(ofEpochNanos(wire.startNanos())),
                Duration.ofNanos(wire.durationNanos()),
                SpanStatus.valueOf(required(wire.status())),
                cutOrNull(wire.errorType(), MAX_NAME),
                cutOrNull(wire.errorMessage(), LogRecord.MAX_MESSAGE_LENGTH),
                limited(wire.attributes(), SpanRecord.MAX_ATTRIBUTES, BatchReader::attributeValue));
    }

    private static LogRecord log(WireBatch.Log wire, InstanceId instance, Times times) {
        // The MDC key for the trace id is configurable, so any text can arrive here; the line is still worth keeping.
        return new LogRecord(
                times.check(ofEpochNanos(wire.timeNanos())),
                instance,
                LogLevel.valueOf(required(wire.level())),
                cut(required(wire.logger()), MAX_NAME),
                cut(required(wire.thread()), MAX_NAME),
                cut(required(wire.message()), LogRecord.MAX_MESSAGE_LENGTH),
                matchingOrNull(TRACE_ID, wire.traceId()),
                matchingOrNull(SPAN_ID, wire.spanId()),
                cutOrNull(wire.errorType(), MAX_NAME),
                cutOrNull(wire.stackTrace(), MAX_STACK_TRACE));
    }

    /** Smaller buckets are merged into this Optic's; larger ones keep their own start or move to the one before. */
    private Instant bucketStart(long startMillis, Times times) {
        times.check(Instant.ofEpochMilli(startMillis));
        long size = resolution.toMillis();
        return Instant.ofEpochMilli(Math.floorDiv(startMillis, size) * size);
    }

    private static LatencyHistogram histogram(WireBatch.Histogram wire) {
        long[] pairs = required(wire.buckets());
        long[] counts = new long[HistogramBuckets.COUNT];
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            int index = Math.toIntExact(pairs[i]);
            if (index < 0 || index >= counts.length) {
                throw new IllegalArgumentException("No histogram bucket " + index);
            }
            counts[index] = pairs[i + 1];
        }
        return LatencyHistogram.of(counts, wire.sumMicros(), wire.maxMicros());
    }

    private static <V> Map<String, V> limited(
            @Nullable Map<String, V> values, int maxEntries, Function<V, V> limitValue) {
        return values == null
                ? Map.of()
                : values.entrySet().stream()
                        .limit(maxEntries)
                        .collect(Collectors.toMap(
                                entry -> cut(entry.getKey(), MAX_NAME),
                                entry -> limitValue.apply(entry.getValue()),
                                (first, second) -> first));
    }

    private static String attributeValue(String value) {
        return cut(value, SpanRecord.MAX_ATTRIBUTE_VALUE_LENGTH);
    }

    private static Instant ofEpochNanos(long nanos) {
        return Instant.ofEpochSecond(Math.floorDiv(nanos, 1_000_000_000L), Math.floorMod(nanos, 1_000_000_000L));
    }

    private static String matching(Pattern pattern, String id) {
        if (!pattern.matcher(id).matches()) {
            throw new IllegalArgumentException("Not a valid id");
        }
        return id;
    }

    private static @Nullable String matchingOrNull(Pattern pattern, @Nullable String id) {
        return id != null && pattern.matcher(id).matches() ? id : null;
    }

    private static <T> T required(@Nullable T value) {
        if (value == null) {
            throw new IllegalArgumentException("Missing value");
        }
        return value;
    }

    private static String cut(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static @Nullable String cutOrNull(@Nullable String value, int max) {
        return value == null ? null : cut(value, max);
    }

    private static int size(@Nullable List<?> records) {
        return records == null ? 0 : records.size();
    }

    /** Times this Optic can store. A bucket far in the future would block its slot in the store. */
    private record Times(Instant oldest, Instant newest) {

        Instant check(Instant time) {
            if (time.isBefore(oldest) || time.isAfter(newest)) {
                throw new IllegalArgumentException("Outside the retention");
            }
            return time;
        }
    }
}
