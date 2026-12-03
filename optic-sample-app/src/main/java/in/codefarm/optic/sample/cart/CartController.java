package in.codefarm.optic.sample.cart;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/cart")
class CartController {

    @GetMapping
    Cart get() {
        List<String> items = List.of("p-100", "p-300");
        return new Cart(items, items.size());
    }
}
