package in.codefarm.optic.collect.remote;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Gzipped JSON, with the limits both sides agree on (LLD §20.4, §20.5). */
public final class WireFormat {

    public static final int PROTOCOL = 1;
    public static final String PROTOCOL_HEADER = "X-Optic-Protocol";
    public static final String PATH = "/api/ingest";

    static final int MAX_RECORDS = 5_000;
    static final int MAX_BYTES = 8 * 1024 * 1024;

    // Optic's own mapper: the host application's Jackson settings must not change the protocol.
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Lets a later version add numbers that older senders don't send.
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private WireFormat() {}

    static byte[] toJson(WireBatch batch) {
        return MAPPER.writeValueAsBytes(batch);
    }

    static byte[] gzip(byte[] json) {
        var out = new ByteArrayOutputStream(json.length / 8 + 64);
        try (var gzip = new GZIPOutputStream(out)) {
            gzip.write(json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** Unpacks at most {@link #MAX_BYTES}, whatever the compressed size promises. */
    static byte[] gunzip(InputStream body) throws IOException, BatchRefusedException {
        try (var gzip = new GZIPInputStream(body)) {
            byte[] json = gzip.readNBytes(MAX_BYTES + 1);
            if (json.length > MAX_BYTES) {
                throw BatchRefusedException.tooLarge("more than " + MAX_BYTES + " bytes when unpacked");
            }
            return json;
        }
    }

    static WireBatch fromJson(byte[] json) throws BatchRefusedException {
        try {
            WireBatch batch = MAPPER.readValue(json, WireBatch.class);
            if (batch == null) {
                throw BatchRefusedException.malformed("empty batch");
            }
            return batch;
        } catch (JacksonException e) {
            throw BatchRefusedException.malformed("not a valid batch");
        }
    }
}
