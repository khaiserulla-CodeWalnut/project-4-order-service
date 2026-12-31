package com.khaiserulla.order_service.service;

import com.khaiserulla.order_service.dto.CreateOrderRequest;
import com.khaiserulla.order_service.dto.OrderResponse;
import com.khaiserulla.order_service.messaging.OrderPlacedEvent;
import com.khaiserulla.order_service.messaging.OutboxTrace;
import com.khaiserulla.order_service.messaging.RabbitConfig;
import com.khaiserulla.order_service.model.Order;
import com.khaiserulla.order_service.model.OutboxEvent;
import com.khaiserulla.order_service.repository.OrderRepository;
import com.khaiserulla.order_service.repository.OutboxRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class OrderService {
    private final OrderRepository orders;
    private final OutboxRepository outbox;
    private final JsonMapper json;          // Spring Boot's JSON tool, the same one that writes API responses
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    public OrderService(OrderRepository orders, OutboxRepository outbox, JsonMapper json) {
        this.orders = orders;
        this.outbox = outbox;
        this.json = json;
    }

    // One transaction: the order and its event are saved together, or not at all
    @Transactional
    public OrderResponse placeOrder(CreateOrderRequest request) {
        var saved = orders.save(new Order(request.customerId(), request.description(),
                request.amount(), request.taxRate()));

        var event = OrderPlacedEvent.from(saved);
        outbox.save(new OutboxEvent(event.eventId(), RabbitConfig.ORDERS_EXCHANGE,
                RabbitConfig.ORDER_PLACED_KEY, json.writeValueAsString(event), OutboxTrace.current()));

        log.info("Order {} placed, OrderPlaced event {} queued", saved.getId(), event.eventId());
        return OrderResponse.from(saved);
    }

    public OrderResponse getOrder(Long id) {
        return OrderResponse.from(orders.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found with id " + id)));
    }
}