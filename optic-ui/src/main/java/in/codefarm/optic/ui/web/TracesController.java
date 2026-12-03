package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.TraceCriteria;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.query.TraceView;
import in.codefarm.optic.ui.view.UiContext;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class TracesController {

    static final int LIST_LIMIT = 100;

    private final TraceQuery traces;

    public TracesController(TraceQuery traces) {
        this.traces = traces;
    }

    @GetMapping("/traces")
    public String list(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "route", required = false) @Nullable String route,
            @RequestParam(name = "minMs", required = false) @Nullable Long minMs,
            @RequestParam(name = "errors", defaultValue = "false") boolean errorsOnly,
            Model model) {
        addRows(ui, route, minMs, errorsOnly, model);
        model.addAttribute("routes", traces.routes(ui.timeRange(), ui.scope()));
        return "optic/traces";
    }

    @GetMapping("/fragments/traces")
    public String table(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "route", required = false) @Nullable String route,
            @RequestParam(name = "minMs", required = false) @Nullable Long minMs,
            @RequestParam(name = "errors", defaultValue = "false") boolean errorsOnly,
            Model model) {
        addRows(ui, route, minMs, errorsOnly, model);
        return "optic/traces :: table";
    }

    @GetMapping("/traces/{traceId}")
    public String detail(
            @PathVariable String traceId,
            @RequestParam(name = "span", required = false) @Nullable String spanId,
            HttpServletResponse response,
            Model model) {
        Optional<TraceView> view = traces.detail(traceId);
        model.addAttribute("traceId", traceId);
        if (view.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return "optic/trace-missing";
        }
        model.addAttribute("trace", view.get());
        model.addAttribute("selected", view.get().selected(spanId));
        return "optic/trace";
    }

    @GetMapping("/fragments/span")
    public String span(
            @RequestParam("traceId") String traceId,
            @RequestParam("spanId") String spanId,
            HttpServletResponse response,
            Model model) {
        Optional<TraceView> view = traces.detail(traceId);
        if (view.isEmpty() || view.get().span(spanId).isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return "optic/trace-missing :: missing";
        }
        model.addAttribute("trace", view.get());
        model.addAttribute("selected", view.get().span(spanId).get());
        return "optic/trace :: panel";
    }

    private void addRows(UiContext ui, @Nullable String route, @Nullable Long minMs, boolean errorsOnly, Model model) {
        String routeFilter = route == null || route.isBlank() ? null : route;
        Duration minDuration = minMs == null || minMs <= 0 ? null : Duration.ofMillis(minMs);
        var criteria = new TraceCriteria(ui.timeRange(), ui.scope(), routeFilter, minDuration, errorsOnly, LIST_LIMIT);
        var rows = traces.search(criteria);
        model.addAttribute("rows", rows);
        model.addAttribute("route", routeFilter == null ? "" : routeFilter);
        model.addAttribute("minMs", minMs == null ? "" : minMs.toString());
        model.addAttribute("errorsOnly", errorsOnly);
        model.addAttribute(
                "maxDurationNanos",
                rows.stream().mapToLong(row -> row.duration().toNanos()).max().orElse(0));
    }
}
