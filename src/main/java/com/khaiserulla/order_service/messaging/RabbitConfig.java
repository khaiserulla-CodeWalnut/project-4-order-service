package com.khaiserulla.order_service.messaging;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {
    public static final String ORDERS_EXCHANGE = "orders";
    public static final String ORDER_PLACED_KEY = "order.placed";

    // Spring creates the exchange in RabbitMQ at startup if it doesn't exist.
    // durable = true: it survives a RabbitMQ restart.
    @Bean
    TopicExchange ordersExchange() {
        return new TopicExchange(ORDERS_EXCHANGE, true, false);
    }

    // Send messages as JSON, not Java's binary format, so any service can read them
    @Bean
    MessageConverter jsonMessageConverter() {
        return new JacksonJsonMessageConverter();
    }
}