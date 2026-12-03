package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.BusinessCard;
import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.ui.view.UiContext;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class BusinessController {

    private final BusinessMetricQuery business;

    public BusinessController(BusinessMetricQuery business) {
        this.business = business;
    }

    @GetMapping("/business")
    public String page(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "metric", defaultValue = "") String metric,
            Model model) {
        List<BusinessCard> cards = business.list(ui.timeRange(), ui.scope());
        model.addAttribute("cards", cards);
        model.addAttribute(
                "selected",
                cards.stream()
                        .filter(card -> card.name().equals(metric))
                        .findFirst()
                        .orElse(cards.isEmpty() ? null : cards.getFirst()));
        return "optic/business";
    }

    @GetMapping("/fragments/business")
    public String cards(@ModelAttribute("ui") UiContext ui, Model model) {
        model.addAttribute("cards", business.list(ui.timeRange(), ui.scope()));
        return "optic/business :: cards";
    }
}
