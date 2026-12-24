package in.codefarm.optic.autoconfigure.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.InstanceQuery;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class OpticIngestTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class ReceiverApplication {}

    @Nested
    @SpringBootTest(classes = ReceiverApplication.class, properties = "optic.flush-interval=10m")
    @AutoConfigureMockMvc
    class WithoutToken {

        @Autowired
        MockMvc mvc;

        @Autowired
        SignalFlusher flusher;

        @Autowired
        InstanceQuery instances;

        @Test
        void acceptsAServiceOnTheSameMachine() throws Exception {
            mvc.perform(ingest("payments")).andExpect(status().isAccepted());
            flusher.flush();

            assertThat(instances.services()).contains("payments");
        }

        @ParameterizedTest
        @CsvSource({"10.0.0.7,localhost", "127.0.0.1,optic.example.com", "127.0.0.1,127.evil.example"})
        void refusesOtherMachines(String address, String host) throws Exception {
            mvc.perform(ingest("payments", address, host)).andExpect(status().isForbidden());
        }

        @ParameterizedTest
        @ValueSource(strings = {"Forwarded", "X-Forwarded-For", "x-forwarded-proto"})
        void refusesProxiedRequests(String header) throws Exception {
            mvc.perform(ingest("payments").header(header, "x")).andExpect(status().isForbidden());
        }

        @ParameterizedTest
        @ValueSource(strings = {"localhost", "localhost:8080", "127.0.0.1:8080", "[::1]:8080", "[::1]"})
        void acceptsEveryNameOfTheSameMachine(String host) throws Exception {
            mvc.perform(ingest("payments", "127.0.0.1", host)).andExpect(status().isAccepted());
        }

        @ParameterizedTest
        @ValueSource(strings = {"text/plain", "application/x-www-form-urlencoded", "multipart/form-data"})
        void refusesWhatAWebsiteCanPostWithoutAsking(String contentType) throws Exception {
            mvc.perform(ingest("payments").contentType(contentType)).andExpect(status().isUnsupportedMediaType());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "0", "2", "x"})
        void refusesOtherProtocols(String protocol) throws Exception {
            var request = post("/optic/api/ingest")
                    .header("Host", "localhost")
                    .header("X-Optic-Protocol", protocol)
                    .contentType("application/json")
                    .content(body("payments"));
            mvc.perform(request).andExpect(status().isUpgradeRequired());
        }

        @Test
        void refusesBrokenBodies() throws Exception {
            mvc.perform(ingest("payments").content("{}")).andExpect(status().isBadRequest());
            mvc.perform(ingest("payments").content(gzip("{}"))).andExpect(status().isBadRequest());
            mvc.perform(ingest("payments").content(gzip(" ".repeat(9 * 1024 * 1024))))
                    .andExpect(status().isContentTooLarge());
        }

        @Test
        void asksToRetryWhenTheQueueIsFull() throws Exception {
            flusher.flush();
            for (int i = 0; i < 64; i++) {
                mvc.perform(ingest("payments")).andExpect(status().isAccepted());
            }
            mvc.perform(ingest("payments"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "2"));
            flusher.flush();
            mvc.perform(ingest("payments")).andExpect(status().isAccepted());
        }
    }

    @Nested
    @SpringBootTest(
            classes = ReceiverApplication.class,
            properties = {"optic.token=s3cret", "optic.ui.access=DISABLED", "optic.ui.path=/ops"})
    @AutoConfigureMockMvc
    class WithTokenAndWithoutPages {

        @Autowired
        MockMvc mvc;

        @Test
        void everyoneNeedsTheToken() throws Exception {
            mvc.perform(at("/ops", "127.0.0.1", "localhost")).andExpect(status().isUnauthorized());
            mvc.perform(at("/ops", "127.0.0.1", "localhost").header("Authorization", "Bearer wrong"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(at("/ops", "10.0.0.7", "optic.example.com").header("Authorization", "Bearer s3cret"))
                    .andExpect(status().isAccepted());
        }

        @Test
        void pagesStayHidden() throws Exception {
            mvc.perform(get("/ops")).andExpect(status().isNotFound());
        }
    }

    @Nested
    @SpringBootTest(classes = ReceiverApplication.class, properties = "optic.token=s3cret")
    @AutoConfigureMockMvc
    class WithTokenAndLocalPages {

        @Autowired
        MockMvc mvc;

        @Test
        void otherMachinesMaySendButNotLook() throws Exception {
            mvc.perform(ingest("payments", "10.0.0.7", "optic").header("Authorization", "Bearer s3cret"))
                    .andExpect(status().isAccepted());
            mvc.perform(get("/optic").with(request -> {
                        request.setRemoteAddr("10.0.0.7");
                        return request;
                    }))
                    .andExpect(status().isForbidden());
        }

        @Test
        void configPageNeverShowsTheToken() throws Exception {
            String page = mvc.perform(get("/optic/config"))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            assertThat(page).contains("optic.token").doesNotContain("s3cret");
        }
    }

    static MockHttpServletRequestBuilder ingest(String application) throws IOException {
        return ingest(application, "127.0.0.1", "localhost");
    }

    static MockHttpServletRequestBuilder ingest(String application, String address, String host) throws IOException {
        return at("/optic", address, host).content(body(application));
    }

    private static MockHttpServletRequestBuilder at(String path, String address, String host) throws IOException {
        return post(path + "/api/ingest")
                .with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                })
                .header("Host", host)
                .header("X-Optic-Protocol", "1")
                .contentType("application/json")
                .content(body("payments"));
    }

    private static byte[] body(String application) throws IOException {
        return gzip("""
                {"sender":"%s","sequence":1,
                 "instance":{"application":"%s","host":"box","port":8081,"startedAtMillis":0,"resolutionMillis":10000}}""".formatted(UUID.randomUUID(), application));
    }

    private static byte[] gzip(String json) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(out)) {
            gzip.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }
}
