package in.codefarm.optic.ui.view;

import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.query.InstanceRow;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.TimeRange;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Per-request UI state shared by every page (exposed as {@code ui}): base path, selected range and instance, and
 * helpers that build links which keep those selections.
 *
 * @param path base path of the UI
 * @param currentPath path of the current page relative to {@code path}
 * @param currentParams query parameters of the current page other than range and instance
 * @param range selected range preset
 * @param timeRange resolved time window
 * @param instance selected instance key, or {@code null} for all instances
 * @param instances active instances
 * @param application application name
 * @param assetVersion cache-busting version for asset URLs
 */
public record UiContext(
        String path,
        String currentPath,
        Map<String, String> currentParams,
        RangePreset range,
        TimeRange timeRange,
        @Nullable String instance,
        List<InstanceRow> instances,
        String application,
        String assetVersion) {

    public UiContext {
        currentParams = Map.copyOf(currentParams);
        instances = List.copyOf(instances);
    }

    public InstanceScope scope() {
        return new InstanceScope(instance);
    }

    public List<RangePreset> ranges() {
        return Arrays.asList(RangePreset.values());
    }

    public boolean isSelected(RangePreset preset) {
        return range == preset;
    }

    public boolean isSelectedInstance(String key) {
        return key.equals(instance);
    }

    /** Link to a UI page keeping the selected range and instance. */
    public String href(String page) {
        return href(page, Map.of());
    }

    /** Link to a UI page with extra parameters, keeping the selected range and instance. */
    public String href(String page, Map<String, ?> params) {
        Map<String, Object> all = new LinkedHashMap<>(params);
        all.putIfAbsent("range", range.label());
        if (instance != null) {
            all.putIfAbsent("instance", instance);
        }
        return path + page + query(all);
    }

    /** Link with one extra parameter. */
    public String href(String page, String name, String value) {
        return href(page, Map.of(name, value));
    }

    /** Link with two extra parameters, in order. */
    public String href(String page, String name1, String value1, String name2, String value2) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(name1, value1);
        params.put(name2, value2);
        return href(page, params);
    }

    public String endpointHref(EndpointKey endpoint) {
        return href("/endpoints/detail", "method", endpoint.method(), "route", endpoint.route());
    }

    public String tracesHref(EndpointKey endpoint) {
        return href("/traces", "route", endpoint.route());
    }

    public String traceHref(String traceId) {
        return href("/traces/" + encode(traceId));
    }

    /** Link to one view of a trace with a span selected; blank or missing values are left out. */
    public String traceHref(String traceId, @Nullable String view, @Nullable String spanId) {
        return spanHref("/traces/" + encode(traceId), null, view, spanId);
    }

    /** Link to the panel of one span. */
    public String spanFragmentHref(String traceId, String view, String spanId) {
        return spanHref("/fragments/span", traceId, view, spanId);
    }

    private String spanHref(String page, @Nullable String traceId, @Nullable String view, @Nullable String spanId) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (traceId != null) {
            params.put("traceId", traceId);
        }
        if (view != null) {
            params.put("view", view);
        }
        if (spanId != null) {
            params.put(traceId == null ? "span" : "spanId", spanId);
        }
        return href(page, params);
    }

    public String seriesHref(String metric) {
        return href("/api/series", "metric", metric);
    }

    public String seriesHref(String metric, EndpointKey endpoint) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("metric", metric);
        params.put("method", endpoint.method());
        params.put("route", endpoint.route());
        return href("/api/series", params);
    }

    public String businessSeriesHref(String name, String unit) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("metric", "business");
        params.put("name", name);
        params.put("unit", unit);
        return href("/api/series", params);
    }

    /** Action URL of the current page, for GET forms. */
    public String currentHref() {
        return path + currentPath;
    }

    /** Same page and parameters with another range. */
    public String rangeHref(RangePreset preset) {
        Map<String, Object> params = new LinkedHashMap<>(currentParams);
        params.put("range", preset.label());
        if (instance != null) {
            params.put("instance", instance);
        }
        return path + currentPath + query(params);
    }

    /** Link to a static asset. */
    public String asset(String file) {
        return path + "/assets/" + file + "?v=" + encode(assetVersion);
    }

    private static String query(Map<String, ?> params) {
        StringBuilder query = new StringBuilder();
        params.forEach((name, value) -> {
            if (value != null && !value.toString().isEmpty()) {
                query.append(query.isEmpty() ? '?' : '&')
                        .append(encode(name))
                        .append('=')
                        .append(encode(value.toString()));
            }
        });
        return query.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
