package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.InstanceQuery;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.TimeRange;
import in.codefarm.optic.ui.view.Formatters;
import in.codefarm.optic.ui.view.UiContext;
import in.codefarm.optic.ui.view.UiSettings;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

/** Adds {@code ui} and {@code fmt} to every Optic page; scoped to Optic's own controllers. */
@ControllerAdvice(basePackageClasses = OpticModelAdvice.class)
public class OpticModelAdvice {

    private static final Set<String> SHARED_PARAMS = Set.of("range", "service", "instance");

    private final UiSettings settings;
    private final InstanceQuery instances;
    private final Clock clock;
    private final Formatters formatters = new Formatters(ZoneId.systemDefault());

    public OpticModelAdvice(UiSettings settings, InstanceQuery instances, Clock clock) {
        this.settings = settings;
        this.instances = instances;
        this.clock = clock;
    }

    @ModelAttribute("ui")
    public UiContext ui(
            HttpServletRequest request,
            @RequestParam(name = "range", defaultValue = "") String range,
            @RequestParam(name = "service", defaultValue = "") String service,
            @RequestParam(name = "instance", defaultValue = "") String instance) {
        RangePreset preset = RangePreset.parse(range);
        return new UiContext(
                settings.path(),
                currentPath(request),
                currentParams(request),
                preset,
                TimeRange.ending(clock.instant(), preset),
                service.isBlank() ? null : service,
                instances.services(),
                instance.isBlank() || !belongsTo(instance, service) ? null : instance,
                instances.list().stream()
                        .filter(row -> service.isBlank() || row.application().equals(service))
                        .toList(),
                settings.application(),
                settings.assetVersion());
    }

    @ModelAttribute("fmt")
    public Formatters fmt() {
        return formatters;
    }

    /** Choosing another service keeps the old instance in the submitted form. */
    private static boolean belongsTo(String instanceKey, String service) {
        return service.isBlank() || instanceKey.startsWith(service + "@");
    }

    private String currentPath(HttpServletRequest request) {
        String uri = request.getRequestURI().substring(request.getContextPath().length());
        return uri.startsWith(settings.path()) ? uri.substring(settings.path().length()) : uri;
    }

    private static Map<String, String> currentParams(HttpServletRequest request) {
        Map<String, String> params = new LinkedHashMap<>();
        request.getParameterMap().forEach((name, values) -> {
            if (!SHARED_PARAMS.contains(name) && values.length > 0) {
                params.put(name, values[0]);
            }
        });
        return params;
    }
}
