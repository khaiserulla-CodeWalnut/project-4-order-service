package com.khaiserulla.order_service.dto;

import com.khaiserulla.order_service.model.Order;
import com.khaiserulla.order_service.model.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record OrderResponse(Long id, Long customerId, String description, BigDecimal amount,
                            BigDecimal taxRate, OrderStatus status, Instant createdAt) {

    public static OrderResponse from(Order order) {
        return new OrderResponse(order.getId(), order.getCustomerId(), order.getDescription(),
                order.getAmount(), order.getTaxRate(), order.getStatus(), order.getCreatedAt());
    }
}