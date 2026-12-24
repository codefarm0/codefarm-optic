package in.codefarm.optic.autoconfigure.ingest;

import in.codefarm.optic.collect.remote.BatchReader;
import in.codefarm.optic.collect.remote.BatchRefusedException;
import in.codefarm.optic.collect.remote.IngestQueue;
import in.codefarm.optic.collect.remote.ReceivedBatch;
import in.codefarm.optic.collect.remote.WireFormat;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Takes batches from other services and queues them for the flusher; never writes to a store itself. */
@RestController
public class OpticIngestController {

    private static final String RETRY_AFTER_SECONDS = "2";

    private final IngestAccess access;
    private final BatchReader reader;
    private final IngestQueue queue;
    private final IngestMetrics metrics;

    public OpticIngestController(@Nullable String token, BatchReader reader, IngestQueue queue, IngestMetrics metrics) {
        this.access = new IngestAccess(token);
        this.reader = reader;
        this.queue = queue;
        this.metrics = metrics;
    }

    // JSON only: browsers then ask first (CORS preflight), so no website can post here.
    @PostMapping(path = "${optic.ui.path:/optic}" + WireFormat.PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> receive(
            HttpServletRequest request,
            @RequestHeader(name = WireFormat.PROTOCOL_HEADER, defaultValue = "") String protocol) {
        return switch (access.check(request)) {
            case TOKEN_NEEDED ->
                answer(HttpStatus.FORBIDDEN, "Without optic.token, only services on the same machine may send data");
            case WRONG_TOKEN -> answer(HttpStatus.UNAUTHORIZED, "optic.token is missing or different");
            case ALLOWED ->
                protocol.equals(Integer.toString(WireFormat.PROTOCOL))
                        ? enqueue(request)
                        : answer(HttpStatus.UPGRADE_REQUIRED, "This Optic speaks protocol " + WireFormat.PROTOCOL);
        };
    }

    private ResponseEntity<String> enqueue(HttpServletRequest request) {
        ReceivedBatch batch;
        try {
            batch = reader.read(request.getInputStream());
        } catch (BatchRefusedException e) {
            metrics.refused();
            return answer(e.isTooLarge() ? HttpStatus.CONTENT_TOO_LARGE : HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (IOException e) {
            metrics.refused();
            return answer(HttpStatus.BAD_REQUEST, "The body is not complete gzip data");
        }
        return switch (queue.offer(batch)) {
            case ACCEPTED -> {
                metrics.accepted(batch.rejected());
                yield ResponseEntity.accepted().build();
            }
            case DUPLICATE -> ResponseEntity.accepted().build();
            case FULL ->
                ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                        .build();
        };
    }

    private static ResponseEntity<String> answer(HttpStatus status, @Nullable String reason) {
        return ResponseEntity.status(status).contentType(MediaType.TEXT_PLAIN).body(reason);
    }
}
