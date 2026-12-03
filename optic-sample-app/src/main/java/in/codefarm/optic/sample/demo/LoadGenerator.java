package in.codefarm.optic.sample.demo;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Sends a realistic mix of requests to the sample's own API: browse, cart, orders, payments, plus a configurable share
 * of failing requests. Each request runs on its own virtual thread. Demo profile only.
 */
@Component
@Profile("demo")
public class LoadGenerator implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(LoadGenerator.class);
    private static final List<String> CHANNELS = List.of("web", "web", "web", "app", "app", "partner");
    private static final List<String> PRODUCTS = List.of("p-100", "p-200", "p-300", "p-400");

    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "demo-load-ticker");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicLong sent = new AtomicLong();
    private volatile @Nullable RestClient client;
    private @Nullable ScheduledFuture<?> tick;
    private @Nullable LoadSettings settings;
    private @Nullable Instant stopsAt;

    @EventListener
    void onWebServerReady(WebServerInitializedEvent event) {
        client = RestClient.create("http://localhost:" + event.getWebServer().getPort());
    }

    public synchronized LoadStatus start(LoadSettings newSettings) {
        stop();
        settings = newSettings;
        stopsAt = Instant.now().plus(newSettings.duration());
        sent.set(0);
        tick = ticker.scheduleAtFixedRate(this::tick, 0, 1, TimeUnit.SECONDS);
        log.info(
                "Demo load started: {} req/s, {}% errors, for {}s",
                newSettings.requestsPerSecond(),
                Math.round(newSettings.errorRate() * 100),
                newSettings.duration().toSeconds());
        return status();
    }

    public synchronized LoadStatus stop() {
        if (tick != null) {
            tick.cancel(false);
            tick = null;
            log.info("Demo load stopped after {} requests", sent.get());
        }
        settings = null;
        stopsAt = null;
        return status();
    }

    public synchronized LoadStatus status() {
        return new LoadStatus(tick != null, settings, stopsAt, sent.get());
    }

    @Override
    public void destroy() {
        stop();
        ticker.shutdownNow();
        requests.shutdownNow();
    }

    private void tick() {
        LoadSettings current;
        synchronized (this) {
            current = settings;
            if (current == null || stopsAt == null) {
                return;
            }
            if (Instant.now().isAfter(stopsAt)) {
                stop();
                return;
            }
        }
        long spacingNanos = TimeUnit.SECONDS.toNanos(1) / current.requestsPerSecond();
        for (int i = 0; i < current.requestsPerSecond(); i++) {
            long delayNanos = i * spacingNanos;
            requests.submit(() -> {
                TimeUnit.NANOSECONDS.sleep(delayNanos);
                send(current.errorRate());
                return null;
            });
        }
    }

    private void send(double errorRate) {
        RestClient rest = client;
        if (rest == null) {
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double pick = random.nextDouble();
        sent.incrementAndGet();
        if (random.nextDouble() < errorRate) {
            call(rest.get().uri("/demo/fail"));
        } else if (pick < 0.30) {
            call(rest.get().uri("/api/products"));
        } else if (pick < 0.45) {
            call(rest.get().uri("/api/cart"));
        } else if (pick < 0.70) {
            call(rest.post()
                    .uri("/api/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "channel", pick(CHANNELS, random),
                            "productId", pick(PRODUCTS, random),
                            "quantity", random.nextInt(1, 4))));
        } else if (pick < 0.85) {
            call(rest.get()
                    .uri("/api/orders/{id}", random.nextDouble() < 0.2 ? "unknown" : "o-" + random.nextInt(100)));
        } else {
            call(rest.post()
                    .uri("/api/payments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("orderId", "o-" + random.nextInt(10_000), "amount", random.nextInt(10, 500))));
        }
    }

    private static void call(RestClient.RequestHeadersSpec<?> request) {
        try {
            request.exchange((req, response) -> response.getStatusCode());
        } catch (RuntimeException e) {
            // Load generation is best effort; the server side records what happened.
        }
    }

    private static String pick(List<String> values, ThreadLocalRandom random) {
        return values.get(random.nextInt(values.size()));
    }
}
