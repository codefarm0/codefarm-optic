package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.ServiceMap;
import in.codefarm.optic.query.ServiceMapOptions;
import in.codefarm.optic.query.ServiceMapQuery;
import in.codefarm.optic.query.ServiceMapSelection;
import in.codefarm.optic.ui.view.MapState;
import in.codefarm.optic.ui.view.UiContext;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Which services call each other (LLD §20.8a). */
@Controller
public class ServiceMapController {

    private final ServiceMapQuery query;

    public ServiceMapController(ServiceMapQuery query) {
        this.query = query;
    }

    @GetMapping("/service-map")
    public String page(@ModelAttribute("ui") UiContext ui, @ModelAttribute ServiceMapRequest request, Model model) {
        addMap(ui, request, model);
        return "optic/service-map";
    }

    /** The same content, drawn for the width the browser reports. */
    @GetMapping("/fragments/service-map")
    public String fragment(@ModelAttribute("ui") UiContext ui, @ModelAttribute ServiceMapRequest request, Model model) {
        addMap(ui, request, model);
        return "optic/service-map :: content";
    }

    private void addMap(UiContext ui, ServiceMapRequest request, Model model) {
        ServiceMap map = query.map(ui.timeRange());
        MapState state = request.state().validFor(map);
        ServiceMapOptions options = request.options(state);
        model.addAttribute("map", map);
        model.addAttribute("state", state);
        model.addAttribute("room", options.width());
        model.addAttribute("diagram", map.diagram(options));
        String focus = state.focus();
        model.addAttribute("shown", focus == null ? map : map.around(focus));
        if (state.selection() instanceof ServiceMapSelection.Service(String name)) {
            model.addAttribute("service", name);
        }
        if (state.selection() instanceof ServiceMapSelection.Connection(String caller, String called)) {
            map.between(caller, called).ifPresent(connection -> {
                model.addAttribute("connection", connection);
                model.addAttribute("traces", query.traces(connection, ui.timeRange()));
            });
        }
    }
}
