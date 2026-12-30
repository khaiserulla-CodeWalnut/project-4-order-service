package com.khaiserulla.order_service.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "orders")   // "order" is a reserved word in SQL (ORDER BY), so the table can't be called that
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long customerId;          // just the number; customers live in the Invoice Service

    @Column(nullable = false)
    private String description;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal taxRate;

    @Enumerated(EnumType.STRING)      // stores "PLACED", not 0
    @Column(nullable = false)
    private OrderStatus status = OrderStatus.PLACED;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();   // Instant = UTC, no timezone confusion

    protected Order() {}              // JPA needs an empty constructor to build objects from rows

    public Order(Long customerId, String description, BigDecimal amount, BigDecimal taxRate) {
        this.customerId = customerId;
        this.description = description;
        this.amount = amount;
        this.taxRate = taxRate;
    }

    public Long getId() { return id; }
    public Long getCustomerId() { return customerId; }
    public String getDescription() { return description; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getTaxRate() { return taxRate; }
    public OrderStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}