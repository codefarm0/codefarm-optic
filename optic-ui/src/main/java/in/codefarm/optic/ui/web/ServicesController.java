package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.ServiceQuery;
import in.codefarm.optic.ui.view.UiContext;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;

@Controller
public class ServicesController {

    private final ServiceQuery services;

    public ServicesController(ServiceQuery services) {
        this.services = services;
    }

    @GetMapping("/services")
    public String page(@ModelAttribute("ui") UiContext ui, Model model) {
        model.addAttribute("rows", services.list(ui.timeRange()));
        return "optic/services";
    }

    @GetMapping("/fragments/services")
    public String table(@ModelAttribute("ui") UiContext ui, Model model) {
        model.addAttribute("rows", services.list(ui.timeRange()));
        return "optic/services :: table";
    }
}
