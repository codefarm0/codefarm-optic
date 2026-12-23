package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.query.WaterfallSpan;
import io.opentelemetry.context.Context;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/** One pooled thread, so a context left behind by a task would show up in the next one. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.task.execution.propagate-context=true",
            "spring.threads.virtual.enabled=false",
            "spring.task.execution.pool.core-size=1",
            "spring.task.execution.pool.max-size=1"
        })
class AsyncRequestPathTest {

    @LocalServerPort
    int port;

    @Autowired
    TraceQuery traces;

    @Autowired
    SignalFlusher flusher;

    @Autowired
    AsyncTaskExecutor executor;

    @Test
    void asyncWorkNestsUnderTheComponentThatStartedIt() {
        for (int request = 0; request < 3; request++) {
            List<WaterfallSpan> spans = requestReport();

            assertThat(spans)
                    .extracting(WaterfallSpan::name)
                    .containsExactly(
                            "http get /test/report",
                            "ReportController.report",
                            "ReportService.start",
                            "ReportWriter.write",
                            "ReportStorage.save");
            assertThat(spans).extracting(WaterfallSpan::depth).containsExactly(0, 1, 2, 3, 4);
        }
    }

    @Test
    void pooledThreadKeepsNoContextAfterTheTask() throws Exception {
        requestReport();

        assertThat(executor.submit(Context::current).get()).isEqualTo(Context.root());
    }

    private List<WaterfallSpan> requestReport() {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        RestClient.create("http://localhost:" + port)
                .get()
                .uri("/test/report")
                .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
                .retrieve()
                .toBodilessEntity();
        return await().atMost(Duration.ofSeconds(15))
                .until(
                        () -> {
                            flusher.flush();
                            return traces.detail(traceId);
                        },
                        // The request and its async work end in any order.
                        found -> found.isPresent() && found.get().spans().size() >= 5)
                .orElseThrow()
                .spans();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableAsync
    @Import({ReportController.class, ReportService.class, ReportWriter.class, ReportStorage.class})
    static class ReportConfiguration {}

    @RestController
    static class ReportController {
        private final ReportService service;

        ReportController(ReportService service) {
            this.service = service;
        }

        @GetMapping("/test/report")
        void report() {
            service.start();
        }
    }

    @Service
    static class ReportService {
        private final ReportWriter writer;

        ReportService(ReportWriter writer) {
            this.writer = writer;
        }

        void start() {
            writer.write();
        }
    }

    @Component
    static class ReportWriter {
        private final ReportStorage storage;

        ReportWriter(ReportStorage storage) {
            this.storage = storage;
        }

        @Async
        void write() {
            storage.save();
        }
    }

    @Component
    static class ReportStorage {
        void save() {}
    }
}
