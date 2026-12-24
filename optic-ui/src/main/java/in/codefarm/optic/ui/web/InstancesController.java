package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.InstanceQuery;
import java.time.Clock;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class InstancesController {

    private final InstanceQuery instances;
    private final Clock clock;

    public InstancesController(InstanceQuery instances, Clock clock) {
        this.instances = instances;
        this.clock = clock;
    }

    @GetMapping("/instances")
    public String page(Model model) {
        addRows(model);
        return "optic/instances";
    }

    @GetMapping("/fragments/instances")
    public String table(Model model) {
        addRows(model);
        return "optic/instances :: table";
    }

    private void addRows(Model model) {
        model.addAttribute("rows", instances.known());
        model.addAttribute("now", clock.instant());
    }
}
