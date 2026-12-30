package com.khaiserulla.order_service;

import com.khaiserulla.order_service.messaging.OutboxRelay;
import com.khaiserulla.order_service.model.OutboxEvent;
import com.khaiserulla.order_service.repository.OutboxRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OutboxRelayTest {
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final OutboxRelay relay = new OutboxRelay(outbox, rabbit);
    private final OutboxEvent first = pending();
    private final OutboxEvent second = pending();

    private OutboxEvent pending() {
        UUID id = UUID.randomUUID();
        return new OutboxEvent(id, "orders", "order.placed", "{\"eventId\":\"" + id + "\"}");
    }

    @Test
    void sendsPersistentJsonAndSavesOnlyAfterPositiveConfirmation() {
        when(outbox.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(first));
        doAnswer(call -> {
            assertNull(first.getPublishedAt());
            verify(outbox, never()).save(any());
            Message message = call.getArgument(2);
            var props = message.getMessageProperties();
            assertArrayEquals(first.getPayload().getBytes(StandardCharsets.UTF_8), message.getBody());
            assertEquals(first.getId().toString(), props.getMessageId());
            assertEquals("application/json", props.getContentType());
            assertEquals("UTF-8", props.getContentEncoding());
            assertEquals(MessageDeliveryMode.PERSISTENT, props.getDeliveryMode());
            CorrelationData confirmation = call.getArgument(3);
            confirmation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(eq("orders"), eq("order.placed"), any(Message.class), any(CorrelationData.class));

        relay.publishPending();
        assertNotNull(first.getPublishedAt());
        verify(outbox).save(first);
    }

    enum Failure { RETURNED, NACK, SEND_ERROR, TIMEOUT }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void failureLeavesBothRowsPendingAndStopsTheBatch(Failure failure) {
        when(outbox.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(first, second));
        doAnswer(call -> {
            Message message = call.getArgument(2);
            assertEquals(first.getId().toString(), message.getMessageProperties().getMessageId());
            CorrelationData correlation = call.getArgument(3);
            switch (failure) {
                case RETURNED -> {
                    correlation.setReturned(new ReturnedMessage(message, 312, "NO_ROUTE", "orders", "order.placed"));
                    correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
                }
                case NACK -> correlation.getFuture().complete(new CorrelationData.Confirm(false, "refused"));
                case SEND_ERROR -> throw new AmqpException("broker unavailable");
                case TIMEOUT -> { /* Leave the real confirmation future incomplete. */ }
            }
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        relay.publishPending();
        verify(rabbit).send(eq("orders"), eq("order.placed"), any(Message.class), any(CorrelationData.class));
        verifyNoMoreInteractions(rabbit);
        verify(outbox, never()).save(any());
        assertNull(first.getPublishedAt());
        assertNull(second.getPublishedAt());
    }

    @Test
    void retryAfterBrokerFailureSendsTheSameEventBeforeTheNextRow() {
        when(outbox.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(first, second));
        doThrow(new AmqpException("offline")).doAnswer(call -> {
            CorrelationData confirmation = call.getArgument(3);
            confirmation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        relay.publishPending();
        assertNull(first.getPublishedAt());
        assertNull(second.getPublishedAt());
        relay.publishPending();

        var deliveries = org.mockito.ArgumentCaptor.forClass(Message.class);
        verify(rabbit, times(3)).send(eq("orders"), eq("order.placed"), deliveries.capture(), any(CorrelationData.class));
        var ids = deliveries.getAllValues().stream().map(m -> m.getMessageProperties().getMessageId()).toList();
        assertEquals(List.of(first.getId().toString(), first.getId().toString(), second.getId().toString()), ids);
        assertNotNull(first.getPublishedAt());
        assertNotNull(second.getPublishedAt());
        verify(outbox).save(first);
        verify(outbox).save(second);
    }

    @Test
    void noPendingRowsMeansNoPublish() {
        when(outbox.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of());
        relay.publishPending();
        verifyNoInteractions(rabbit);
    }
}
