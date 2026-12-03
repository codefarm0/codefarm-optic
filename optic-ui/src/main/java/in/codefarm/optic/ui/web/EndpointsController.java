package in.codefarm.optic.ui.web;

import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.query.EndpointQuery;
import in.codefarm.optic.query.EndpointSort;
import in.codefarm.optic.ui.view.UiContext;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class EndpointsController {

    private final EndpointQuery endpoints;

    public EndpointsController(EndpointQuery endpoints) {
        this.endpoints = endpoints;
    }

    @GetMapping("/endpoints")
    public String page(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "sort", defaultValue = "rpm") String sort,
            Model model) {
        addRows(ui, sort, model);
        return "optic/endpoints";
    }

    @GetMapping("/fragments/endpoints")
    public String table(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "sort", defaultValue = "rpm") String sort,
            Model model) {
        addRows(ui, sort, model);
        return "optic/endpoints :: table";
    }

    @GetMapping("/endpoints/detail")
    public String detail(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam("method") String method,
            @RequestParam("route") String route,
            Model model) {
        var endpoint = new EndpointKey(method, route);
        model.addAttribute("endpoint", endpoint);
        model.addAttribute("detail", endpoints.detail(endpoint, ui.timeRange(), ui.scope()));
        return "optic/endpoint";
    }

    private void addRows(UiContext ui, String sort, Model model) {
        EndpointSort order = EndpointSort.parse(sort);
        var rows = endpoints.list(ui.timeRange(), ui.scope(), order);
        model.addAttribute("sort", order);
        model.addAttribute("rows", rows);
        model.addAttribute(
                "maxRequests",
                rows.stream().mapToLong(row -> row.requests()).max().orElse(0));
    }
}
