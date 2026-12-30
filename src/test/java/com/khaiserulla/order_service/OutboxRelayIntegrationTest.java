package com.khaiserulla.order_service;

import com.khaiserulla.order_service.dto.CreateOrderRequest;
import com.khaiserulla.order_service.messaging.RabbitConfig;
import com.khaiserulla.order_service.model.OutboxEvent;
import com.khaiserulla.order_service.repository.OutboxRepository;
import com.khaiserulla.order_service.service.OrderService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OutboxRelayIntegrationTest {

    @Autowired OrderService orders;
    @Autowired OutboxRepository outbox;
    @Autowired AmqpAdmin admin;          // creates queues and bindings from code
    @Autowired RabbitTemplate rabbit;

    @Test
    void eventStaysPendingWithoutAQueueThenTheSameEventArrivesOnceOneIsBound() throws Exception {
        // 1. No queue is bound to orders / order.placed yet
        var order = orders.placeOrder(new CreateOrderRequest(
                21L, "Unrouted test", new BigDecimal("120.50"), new BigDecimal("18")));
        UUID eventId = outboxRowFor(order.id()).getId();

        // 2. Several relay runs later, RabbitMQ has returned it each time, so it must still be pending
        Thread.sleep(3000);
        assertNull(outbox.findById(eventId).orElseThrow().getPublishedAt(),
                "An event nobody could receive must not be marked published");

        // 3. Bind a queue now. No second order is placed.
        var queue = new Queue("test.order-placed", true, false, true);   // durable, not exclusive, auto-delete
        admin.declareQueue(queue);
        admin.declareBinding(BindingBuilder.bind(queue)
                .to(new TopicExchange(RabbitConfig.ORDERS_EXCHANGE))
                .with(RabbitConfig.ORDER_PLACED_KEY));

        // 4. The original event arrives, with the same eventId
        Message message = rabbit.receive("test.order-placed", 10_000);
        assertNotNull(message, "The pending event should arrive once a queue is bound");
        assertEquals(eventId.toString(), message.getMessageProperties().getMessageId());
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        assertTrue(body.contains("\"eventId\":\"" + eventId + "\""), body);
        assertTrue(body.contains("\"orderId\":" + order.id() + ","), body);

        // 5. Only now is the row marked published
        assertNotNull(waitUntilPublished(eventId).getPublishedAt());
    }

    // ---------- helpers ----------

    // The outbox row whose JSON payload belongs to this order
    private OutboxEvent outboxRowFor(Long orderId) {
        return outbox.findAll().stream()
                .filter(row -> row.getPayload().contains("\"orderId\":" + orderId + ","))
                .findFirst()
                .orElseThrow();
    }

    // The relay marks the row right after the confirm, so give it up to 5 seconds
    private OutboxEvent waitUntilPublished(UUID eventId) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            var row = outbox.findById(eventId).orElseThrow();
            if (row.getPublishedAt() != null) {
                return row;
            }
            Thread.sleep(100);
        }
        fail("Outbox event " + eventId + " was delivered but never marked published");
        return null;
    }
}