package in.codefarm.optic.ui.view;

import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.query.BusinessCard;
import in.codefarm.optic.query.EndpointRow;
import in.codefarm.optic.query.InstanceRow;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.OpenServices;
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
 * Per-request UI state shared by every page (exposed as {@code ui}): base path, selected range, service and instance,
 * and helpers that build links which keep those selections.
 *
 * @param path base path of the UI
 * @param currentPath path of the current page relative to {@code path}
 * @param currentParams query parameters of the current page other than range, service and instance
 * @param range selected range preset
 * @param timeRange resolved time window
 * @param service selected application name, or {@code null} for all
 * @param services names of all known applications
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
        @Nullable String service,
        List<String> services,
        @Nullable String instance,
        List<InstanceRow> instances,
        String application,
        String assetVersion) {

    public UiContext {
        currentParams = Map.copyOf(currentParams);
        services = List.copyOf(services);
        instances = List.copyOf(instances);
    }

    public InstanceScope scope() {
        return new InstanceScope(service, instance);
    }

    public List<RangePreset> ranges() {
        return Arrays.asList(RangePreset.values());
    }

    public boolean isSelected(RangePreset preset) {
        return range == preset;
    }

    /** Pages name the service only when there is something to tell apart. */
    public boolean hasManyServices() {
        return services.size() > 1;
    }

    public boolean isSelectedService(String name) {
        return name.equals(service);
    }

    public boolean isSelectedInstance(String key) {
        return key.equals(instance);
    }

    /** Link to a UI page keeping the selected range, service and instance. */
    public String href(String page) {
        return href(page, Map.of());
    }

    /** Link to a UI page with extra parameters, keeping the selected range, service and instance. */
    public String href(String page, Map<String, ?> params) {
        Map<String, Object> all = new LinkedHashMap<>(params);
        all.putIfAbsent("range", range.label());
        addSelection(all);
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

    private void addSelection(Map<String, Object> params) {
        if (service != null) {
            params.putIfAbsent("service", service);
        }
        if (instance != null) {
            params.putIfAbsent("instance", instance);
        }
    }

    /** Overview of one service; an instance selected before may belong to another one. */
    public String serviceHref(String name) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("range", range.label());
        params.put("service", name);
        return path + query(params);
    }

    /** Link to a page for one service; an instance selected before may belong to another one. */
    public String serviceHref(String page, String service) {
        return serviceHref(page, service, "", "");
    }

    /** A page for one service with an extra parameter; an instance selected before may belong to another one. */
    public String serviceHref(String page, String service, String name, String value) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("range", range.label());
        params.put("service", service);
        params.put(name, value);
        return path + page + query(params);
    }

    public String endpointHref(EndpointRow row) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("method", row.endpoint().method());
        params.put("route", row.endpoint().route());
        return href("/endpoints/detail", ofService(row.service(), params));
    }

    /** Traces of one row in a list that may mix services. */
    public String tracesHref(EndpointRow row) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("route", row.endpoint().route());
        return href("/traces", ofService(row.service(), params));
    }

    public String businessHref(BusinessCard card) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("metric", card.name());
        return href("/business", ofService(card.service(), params));
    }

    private Map<String, Object> ofService(@Nullable String name, Map<String, Object> params) {
        if (name != null && hasManyServices()) {
            params.put("service", name);
        }
        return params;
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

    /** Link to the Flow view of a trace. */
    public String flowHref(String traceId, @Nullable String spanId, OpenServices open, boolean all) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("view", "flow");
        if (spanId != null) {
            params.put("span", spanId);
        }
        addFlow(params, open, all);
        return href("/traces/" + encode(traceId), params);
    }

    /** Link to the diagram alone; the browser adds its width and the selected span. */
    public String flowFragmentHref(String traceId, OpenServices open, boolean all) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("traceId", traceId);
        addFlow(params, open, all);
        return href("/fragments/flow", params);
    }

    private static void addFlow(Map<String, Object> params, OpenServices open, boolean all) {
        params.put("open", open.toParameter());
        if (all) {
            params.put("all", "true");
        }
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

    public String businessSeriesHref(BusinessCard card, String unit) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("metric", "business");
        params.put("name", card.name());
        params.put("unit", unit);
        return href("/api/series", ofService(card.service(), params));
    }

    /** Action URL of the current page, for GET forms. */
    public String currentHref() {
        return path + currentPath;
    }

    /** Same page and parameters with another range. */
    public String rangeHref(RangePreset preset) {
        Map<String, Object> params = new LinkedHashMap<>(currentParams);
        params.put("range", preset.label());
        addSelection(params);
        return path + currentPath + query(params);
    }

    /** A page with these parameters and another range. */
    public String rangeHref(String page, RangePreset preset, Map<String, ?> params) {
        Map<String, Object> all = new LinkedHashMap<>(params);
        all.put("range", preset.label());
        return href(page, all);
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
