package com.khaiserulla.order_service.messaging;

import com.khaiserulla.order_service.model.OutboxEvent;
import com.khaiserulla.order_service.repository.OutboxRepository;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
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
            try {
                rabbit.send(row.getExchange(), row.getRoutingKey(), toMessage(row));
            } catch (Exception e) {
                // RabbitMQ is down: stop here, the row stays unsent and is retried next run
                log.warn("Could not publish outbox event {}, will retry: {}", row.getId(), e.getMessage());
                return;
            }
            row.markPublished();
            outbox.save(row);    // saved right after each send, so one failure can't undo earlier ones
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