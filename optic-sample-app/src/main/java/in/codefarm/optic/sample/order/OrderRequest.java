package in.codefarm.optic.sample.order;

public record OrderRequest(String channel, String productId, int quantity) {}
