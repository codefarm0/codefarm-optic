package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.TraceCriteria;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.query.TraceView;
import in.codefarm.optic.ui.view.UiContext;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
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
    private static final String FLOW = "flow";
    private static final String WATERFALL = "waterfall";
    private static final Set<String> VIEWS = Set.of(FLOW, "steps", WATERFALL);
    private static final Pattern TRACE_ID = Pattern.compile("[0-9a-f]{32}");

    private final TraceQuery traces;
    private final Clock clock;

    public TracesController(TraceQuery traces, Clock clock) {
        this.traces = traces;
        this.clock = clock;
    }

    @GetMapping("/traces")
    public String list(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "route", required = false) @Nullable String route,
            @RequestParam(name = "minMs", required = false) @Nullable Long minMs,
            @RequestParam(name = "errors", defaultValue = "false") boolean errorsOnly,
            @RequestParam(name = "traceId", defaultValue = "") String searched,
            Model model) {
        String traceId = searched.strip().toLowerCase(Locale.ROOT);
        if (TRACE_ID.matcher(traceId).matches()) {
            return "redirect:" + ui.traceHref(traceId);
        }
        if (!traceId.isEmpty()) {
            model.addAttribute("invalidTraceId", searched.strip());
        }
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
            @RequestParam(name = "view", defaultValue = "") String view,
            @ModelAttribute FlowRequest diagram,
            HttpServletResponse response,
            Model model) {
        Optional<TraceView> trace = traces.detail(traceId);
        model.addAttribute("traceId", traceId);
        if (trace.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return "optic/trace-missing";
        }
        model.addAttribute("trace", trace.get());
        model.addAttribute("arriving", trace.get().isArriving(clock.instant()));
        model.addAttribute("span", spanId);
        // Empty: the page holds Flow and Steps, and CSS shows the one that fits the screen.
        String shown = VIEWS.contains(view) ? view : "";
        model.addAttribute("view", shown);
        if (shown.isEmpty() || shown.equals(FLOW)) {
            model.addAttribute("selected", trace.get().selectedInFlow(spanId));
            model.addAttribute("flow", trace.get().path().flow(diagram.options()));
        } else {
            model.addAttribute("selected", trace.get().selected(spanId));
        }
        return "optic/trace";
    }

    /** The diagram alone, drawn for the width the browser reports. */
    @GetMapping("/fragments/flow")
    public String flow(
            @RequestParam("traceId") String traceId,
            @RequestParam(name = "spanId", required = false) @Nullable String spanId,
            @ModelAttribute FlowRequest diagram,
            HttpServletResponse response,
            Model model) {
        Optional<TraceView> trace = traces.detail(traceId);
        if (trace.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return "optic/trace-missing :: missing";
        }
        model.addAttribute("trace", trace.get());
        model.addAttribute("selected", trace.get().selectedInFlow(spanId));
        model.addAttribute("view", FLOW);
        model.addAttribute("flow", trace.get().path().flow(diagram.options()));
        return "optic/fragments/path :: flow";
    }

    @GetMapping("/fragments/span")
    public String span(
            @RequestParam("traceId") String traceId,
            @RequestParam("spanId") String spanId,
            @RequestParam(name = "view", defaultValue = WATERFALL) String view,
            HttpServletResponse response,
            Model model) {
        Optional<TraceView> trace = traces.detail(traceId);
        if (trace.isEmpty() || trace.get().span(spanId).isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return "optic/trace-missing :: missing";
        }
        model.addAttribute("trace", trace.get());
        model.addAttribute("selected", trace.get().span(spanId).get());
        model.addAttribute("view", view);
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
