package com.khaiserulla.order_service;

import com.khaiserulla.order_service.dto.CreateOrderRequest;
import com.khaiserulla.order_service.model.Order;
import com.khaiserulla.order_service.model.OrderStatus;
import com.khaiserulla.order_service.model.OutboxEvent;
import com.khaiserulla.order_service.repository.OrderRepository;
import com.khaiserulla.order_service.repository.OutboxRepository;
import com.khaiserulla.order_service.service.OrderService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderServiceTest {
    private final OrderRepository orders = mock(OrderRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final JsonMapper json = new JsonMapper();
    private final OrderService service = new OrderService(orders, outbox, json);
    private final CreateOrderRequest request = new CreateOrderRequest(
            2L, "Mobile", new BigDecimal("999.99"), new BigDecimal("18"));

    private Order savedOrder() {
        var order = new Order(request.customerId(), request.description(), request.amount(), request.taxRate());
        ReflectionTestUtils.setField(order, "id", 42L);
        return order;
    }

    @Test
    void savesOrderAndQueuesVersionOneEventWithDatabaseId() {
        when(orders.save(any(Order.class))).thenReturn(savedOrder());
        var result = service.placeOrder(request);

        var submitted = ArgumentCaptor.forClass(Order.class);
        verify(orders).save(submitted.capture());
        var order = submitted.getValue();
        assertEquals(request.customerId(), order.getCustomerId());
        assertEquals(request.description(), order.getDescription());
        assertEquals(request.amount(), order.getAmount());
        assertEquals(request.taxRate(), order.getTaxRate());
        assertEquals(42L, result.id());
        assertEquals(OrderStatus.PLACED, result.status());

        var captured = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(captured.capture());
        var row = captured.getValue();
        assertNull(row.getPublishedAt());
        assertEquals("orders", row.getExchange());
        assertEquals("order.placed", row.getRoutingKey());
        var event = json.readTree(row.getPayload());
        assertEquals(row.getId().toString(), event.get("eventId").asString());
        assertEquals("OrderPlaced", event.get("eventType").asString());
        assertEquals(1, event.get("version").intValue());
        assertDoesNotThrow(() -> Instant.parse(event.get("occurredAt").asString()));
        assertEquals(42L, event.get("orderId").longValue());
        assertEquals(2L, event.get("customerId").longValue());
        assertEquals("Mobile", event.get("description").asString());
        assertEquals(request.amount(), event.get("amount").decimalValue());
        assertEquals(request.taxRate(), event.get("taxRate").decimalValue());
    }

    @Test
    void failedOrderSaveDoesNotQueueAnEvent() {
        var failure = new IllegalStateException("write failed");
        when(orders.save(any(Order.class))).thenThrow(failure);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.placeOrder(request)));
        verifyNoInteractions(outbox);
    }

    @Test
    void outboxFailurePropagatesToTheTransactionBoundary() {
        when(orders.save(any(Order.class))).thenReturn(savedOrder());
        var failure = new IllegalStateException("outbox unavailable");
        when(outbox.save(any(OutboxEvent.class))).thenThrow(failure);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.placeOrder(request)));
    }

    @Test
    void findsExistingOrderWithoutPublishing() {
        when(orders.findById(42L)).thenReturn(Optional.of(savedOrder()));
        var result = service.getOrder(42L);
        assertEquals(42L, result.id());
        assertEquals(request.amount(), result.amount());
        verifyNoInteractions(outbox);
    }

    @Test
    void unknownOrderGives404() {
        when(orders.findById(99L)).thenReturn(Optional.empty());
        var error = assertThrows(ResponseStatusException.class, () -> service.getOrder(99L));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verifyNoInteractions(outbox);
    }
}
