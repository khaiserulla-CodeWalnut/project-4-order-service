package com.khaiserulla.order_service;

import com.khaiserulla.order_service.dto.CreateOrderRequest;
import com.khaiserulla.order_service.messaging.OutboxRelay;
import com.khaiserulla.order_service.messaging.OutboxTrace;
import com.khaiserulla.order_service.model.Order;
import com.khaiserulla.order_service.model.OutboxEvent;
import com.khaiserulla.order_service.repository.OrderRepository;
import com.khaiserulla.order_service.repository.OutboxRepository;
import com.khaiserulla.order_service.service.OrderService;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// The trace survives the outbox: saved with the row, and resumed by the relay when it sends.
class OutboxTraceTest {
    private static final String TRACE_ID = "80d1f14617f071bdf9f8f9cccd5f5f0e";
    private static final String SPAN_ID = "1098bcd4b3398980";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-" + SPAN_ID + "-01";

    // Pretends a request with this trace is running, as the agent would
    private static Scope insideRequestTrace() {
        var span = Span.wrap(SpanContext.create(TRACE_ID, SPAN_ID, TraceFlags.getSampled(), TraceState.getDefault()));
        return Context.root().with(span).makeCurrent();
    }

    @Test
    void currentReturnsTheRunningTraceAsTraceparent() {
        try (Scope ignored = insideRequestTrace()) {
            assertEquals(TRACEPARENT, OutboxTrace.current());
        }
    }

    @Test
    void currentIsNullWithoutATrace() {
        assertNull(OutboxTrace.current());
    }

    @Test
    void resumeMakesTheSavedTraceCurrentAndRestoresAfterwards() {
        try (Scope ignored = OutboxTrace.resume(TRACEPARENT)) {
            assertEquals(TRACE_ID, Span.current().getSpanContext().getTraceId());
            assertEquals(SPAN_ID, Span.current().getSpanContext().getSpanId());
        }
        assertFalse(Span.current().getSpanContext().isValid());
    }

    @Test
    void resumeWithoutATraceparentChangesNothing() {
        try (Scope ignored = OutboxTrace.resume(null)) {
            assertFalse(Span.current().getSpanContext().isValid());
        }
    }

    @Test
    void placedOrderSavesTheRequestTraceWithTheOutboxRow() {
        var orders = mock(OrderRepository.class);
        var outbox = mock(OutboxRepository.class);
        var service = new OrderService(orders, outbox, new JsonMapper());
        when(orders.save(any(Order.class))).thenAnswer(call -> {
            Order order = call.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 42L);
            return order;
        });

        try (Scope ignored = insideRequestTrace()) {
            service.placeOrder(new CreateOrderRequest(2L, "Mobile", new BigDecimal("999.99"), new BigDecimal("18")));
        }

        var row = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(row.capture());
        assertEquals(TRACEPARENT, row.getValue().getTraceparent());
    }

    @Test
    void relaySendsInsideTheSavedTrace() {
        var outbox = mock(OutboxRepository.class);
        var rabbit = mock(RabbitTemplate.class);
        var row = new OutboxEvent(UUID.randomUUID(), "orders", "order.placed", "{}", TRACEPARENT);
        when(outbox.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(row));

        var traceDuringSend = new AtomicReference<String>();
        doAnswer(call -> {
            traceDuringSend.set(Span.current().getSpanContext().getTraceId());
            CorrelationData confirm = call.getArgument(3);
            confirm.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        new OutboxRelay(outbox, rabbit).publishPending();

        assertEquals(TRACE_ID, traceDuringSend.get());
        assertNotNull(row.getPublishedAt());
        assertFalse(Span.current().getSpanContext().isValid());   // nothing left behind on the relay thread
    }
}
