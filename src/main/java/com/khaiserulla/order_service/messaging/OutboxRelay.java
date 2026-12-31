package com.khaiserulla.order_service.messaging;

import com.khaiserulla.order_service.model.OutboxEvent;
import com.khaiserulla.order_service.repository.OutboxRepository;
import io.opentelemetry.context.Scope;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Sends saved events from the outbox table to RabbitMQ. The only class that talks to RabbitMQ.
@Component
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final RabbitTemplate rabbit;

    public OutboxRelay(OutboxRepository outbox, RabbitTemplate rabbit) {
        this.outbox = outbox;
        this.rabbit = rabbit;
    }

    // Runs 1 second after the previous run finished
    @Scheduled(fixedDelay = 1000)
    public void publishPending() {
        for (OutboxEvent row : outbox.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()) {
            if (!deliveredToAQueue(row)) {
                return;   // keep this row and the later ones pending, try again next run
            }
            row.markPublished();
            outbox.save(row);
        }
    }

    // True only if RabbitMQ confirmed the message AND it reached at least one queue
    private boolean deliveredToAQueue(OutboxEvent row) {
        var correlation = new CorrelationData(row.getId().toString());   // ties the answer to this row
        try {
            // Continue the trace of the request that created the row, so the publish joins it
            try (Scope ignored = OutboxTrace.resume(row.getTraceparent())) {
                rabbit.send(row.getExchange(), row.getRoutingKey(), toMessage(row), correlation);
            }

            // Wait for RabbitMQ's answer for this message
            var confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);

            if (!confirm.isAck()) {
                log.warn("RabbitMQ refused outbox event {}: {}", row.getId(), confirm.getReason());
                return false;
            }
            // An ACK also comes for unroutable messages, so check for a return as well
            if (correlation.getReturned() != null) {
                log.warn("No queue bound for {} / {}, outbox event {} stays pending",
                        row.getExchange(), row.getRoutingKey(), row.getId());
                return false;
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            // RabbitMQ down, or no answer within 5 seconds
            log.warn("Could not publish outbox event {}, will retry: {}", row.getId(), e.getMessage());
            return false;
        }
    }

    // The payload is already JSON, so send it as it is, with the right headers
    private Message toMessage(OutboxEvent row) {
        return MessageBuilder.withBody(row.getPayload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .setMessageId(row.getId().toString())                 // = eventId
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)      // survives a RabbitMQ restart
                .build();
    }
}