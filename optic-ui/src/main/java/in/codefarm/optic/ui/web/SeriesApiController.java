package in.codefarm.optic.ui.web;

import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.query.EndpointQuery;
import in.codefarm.optic.query.OverviewQuery;
import in.codefarm.optic.query.SeriesSet;
import in.codefarm.optic.ui.view.UiContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** JSON series for the uPlot charts (LLD §10.1). */
@RestController
public class SeriesApiController {

    static final String PRIMARY = "#1F4FE0";
    static final String SOFT = "#9AABD9";
    static final String WARNING = "#E8590C";

    private final OverviewQuery overview;
    private final EndpointQuery endpoints;
    private final BusinessMetricQuery business;

    public SeriesApiController(OverviewQuery overview, EndpointQuery endpoints, BusinessMetricQuery business) {
        this.overview = overview;
        this.endpoints = endpoints;
        this.business = business;
    }

    @GetMapping("/api/series")
    public SeriesResponse series(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam("metric") String metric,
            @RequestParam(name = "method", required = false) @Nullable String method,
            @RequestParam(name = "route", required = false) @Nullable String route,
            @RequestParam(name = "name", required = false) @Nullable String name,
            @RequestParam(name = "unit", defaultValue = "") String unit) {
        if ("business".equalsIgnoreCase(metric)) {
            if (name == null || name.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Parameter 'name' is required");
            }
            SeriesSet values = business.series(name, ui.timeRange(), ui.scope());
            return new SeriesResponse(
                    values.timestamps(), unit, List.of(new SeriesResponse.Line(name, PRIMARY, values.values("value"))));
        }
        SeriesSet series = method != null && route != null
                ? endpoints
                        .detail(new EndpointKey(method, route), ui.timeRange(), ui.scope())
                        .series()
                : overview.overview(ui.timeRange(), ui.scope()).series();
        return switch (metric.toLowerCase(Locale.ROOT)) {
            case "latency" ->
                new SeriesResponse(
                        series.timestamps(),
                        "ms",
                        List.of(
                                new SeriesResponse.Line("p50", SOFT, series.values("p50")),
                                new SeriesResponse.Line("p95", PRIMARY, series.values("p95")),
                                new SeriesResponse.Line("p99", WARNING, series.values("p99"))));
            case "throughput" ->
                new SeriesResponse(
                        series.timestamps(),
                        "req/s",
                        List.of(new SeriesResponse.Line("req/s", PRIMARY, series.values("throughput"))));
            case "errors" ->
                new SeriesResponse(
                        series.timestamps(),
                        "%",
                        List.of(new SeriesResponse.Line("5xx %", WARNING, asPercent(series.values("errorRate")))));
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown metric " + metric);
        };
    }

    private static List<@Nullable Double> asPercent(List<@Nullable Double> ratios) {
        List<@Nullable Double> percent = new ArrayList<>(ratios.size());
        for (Double ratio : ratios) {
            percent.add(ratio == null ? null : ratio * 100);
        }
        return percent;
    }
}
