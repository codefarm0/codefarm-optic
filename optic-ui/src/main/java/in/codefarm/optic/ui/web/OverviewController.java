package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.query.OverviewQuery;
import in.codefarm.optic.ui.view.UiContext;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;

@Controller
public class OverviewController {

    static final int BUSINESS_CARDS = 4;

    private final OverviewQuery overview;
    private final BusinessMetricQuery business;

    public OverviewController(OverviewQuery overview, BusinessMetricQuery business) {
        this.overview = overview;
        this.business = business;
    }

    @GetMapping({"", "/"})
    public String page(@ModelAttribute("ui") UiContext ui, Model model) {
        model.addAttribute("overview", overview.overview(ui.timeRange(), ui.scope()));
        model.addAttribute(
                "cards",
                business.list(ui.timeRange(), ui.scope()).stream()
                        .limit(BUSINESS_CARDS)
                        .toList());
        return "optic/overview";
    }

    @GetMapping("/fragments/overview-kpis")
    public String kpis(@ModelAttribute("ui") UiContext ui, Model model) {
        model.addAttribute("overview", overview.overview(ui.timeRange(), ui.scope()));
        return "optic/overview :: kpis";
    }

    @GetMapping("/fragments/overview-errors")
    public String errors(@ModelAttribute("ui") UiContext ui, Model model) {
        model.addAttribute("overview", overview.overview(ui.timeRange(), ui.scope()));
        return "optic/overview :: errors";
    }

    @GetMapping("/fragments/overview-tables")
    public String tables(@ModelAttribute("ui") UiContext ui, Model model) {
        model.addAttribute("overview", overview.overview(ui.timeRange(), ui.scope()));
        return "optic/overview :: tables";
    }
}
