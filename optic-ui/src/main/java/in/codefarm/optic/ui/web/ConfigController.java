package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.ConfigReportSource;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class ConfigController {

    private final ConfigReportSource config;

    public ConfigController(ConfigReportSource config) {
        this.config = config;
    }

    @GetMapping("/config")
    public String page(Model model) {
        model.addAttribute("report", config.report());
        return "optic/config";
    }
}
