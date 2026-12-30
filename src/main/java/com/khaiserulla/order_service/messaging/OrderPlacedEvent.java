package com.khaiserulla.order_service.messaging;

import com.khaiserulla.order_service.model.Order;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderPlacedEvent(
        UUID eventId,
        String eventType,
        int version,
        Instant occurredAt,
        Long orderId,
        Long customerId,
        String description,
        BigDecimal amount,
        BigDecimal taxRate) {

    public static OrderPlacedEvent from(Order order) {
        return new OrderPlacedEvent(UUID.randomUUID(), "OrderPlaced", 1, Instant.now(),
                order.getId(), order.getCustomerId(), order.getDescription(),
                order.getAmount(), order.getTaxRate());
    }
}