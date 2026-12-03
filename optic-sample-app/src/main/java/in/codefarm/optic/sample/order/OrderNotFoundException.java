package in.codefarm.optic.sample.order;

public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(String id) {
        super("Order " + id + " not found");
    }
}
