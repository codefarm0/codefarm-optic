package in.codefarm.optic.sample.demo;

import java.time.Duration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Demo-only endpoints: start and stop the load generator, and a route that always fails. */
@RestController
@RequestMapping("/demo")
@Profile("demo")
class DemoController {

    private final LoadGenerator generator;

    DemoController(LoadGenerator generator) {
        this.generator = generator;
    }

    /** Example: {@code /demo/load?rps=20&errorRate=0.05}. Runs for {@code seconds} (default 600), then stops. */
    @GetMapping("/load")
    LoadStatus load(
            @RequestParam(name = "rps", defaultValue = "20") int rps,
            @RequestParam(name = "errorRate", defaultValue = "0.05") double errorRate,
            @RequestParam(name = "seconds", defaultValue = "600") long seconds) {
        return generator.start(new LoadSettings(rps, errorRate, Duration.ofSeconds(seconds)));
    }

    @GetMapping("/load/stop")
    LoadStatus stop() {
        return generator.stop();
    }

    @GetMapping("/load/status")
    LoadStatus status() {
        return generator.status();
    }

    /** Unhandled exception on purpose, so the dashboard shows 5xx errors and a failed trace. */
    @GetMapping("/fail")
    String fail() {
        throw new IllegalStateException("Simulated failure from the demo load generator");
    }
}
