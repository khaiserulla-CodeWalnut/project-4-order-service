package com.khaiserulla.order_service.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox")
public class OutboxEvent {

    @Id
    private UUID id;                  // the same value as the event's eventId

    @Column(nullable = false)
    private String exchange;          // where to send it: "orders"

    @Column(nullable = false)
    private String routingKey;        // "order.placed"

    @Column(nullable = false, columnDefinition = "text")
    private String payload;           // the event as JSON, exactly as it will be sent

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant publishedAt;      // null = not sent yet

    protected OutboxEvent() {}

    public OutboxEvent(UUID id, String exchange, String routingKey, String payload) {
        this.id = id;
        this.exchange = exchange;
        this.routingKey = routingKey;
        this.payload = payload;
    }

    public void markPublished() {
        this.publishedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getExchange() { return exchange; }
    public String getRoutingKey() { return routingKey; }
    public String getPayload() { return payload; }
    public Instant getPublishedAt() { return publishedAt; }
}