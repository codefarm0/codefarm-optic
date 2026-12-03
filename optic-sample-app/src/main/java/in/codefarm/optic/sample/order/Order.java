package in.codefarm.optic.sample.order;

import java.math.BigDecimal;
import java.time.Instant;

public record Order(String id, String channel, String productId, int quantity, BigDecimal total, Instant placedAt) {}
