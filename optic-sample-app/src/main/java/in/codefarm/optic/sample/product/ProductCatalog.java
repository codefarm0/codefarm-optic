package in.codefarm.optic.sample.product;

import io.micrometer.core.annotation.Counted;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class ProductCatalog {

    private static final List<Product> PRODUCTS = List.of(
            new Product("p-100", "Mechanical keyboard", new BigDecimal("89.00")),
            new Product("p-200", "4K monitor", new BigDecimal("329.00")),
            new Product("p-300", "USB-C dock", new BigDecimal("119.00")),
            new Product("p-400", "Noise-cancelling headphones", new BigDecimal("199.00")));

    @Counted(
            value = "catalog.views",
            extraTags = {"optic.business", "true"})
    public List<Product> all() {
        return PRODUCTS;
    }

    public Optional<Product> find(String id) {
        return PRODUCTS.stream().filter(product -> product.id().equals(id)).findFirst();
    }
}
