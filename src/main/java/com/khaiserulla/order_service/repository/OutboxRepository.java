package com.khaiserulla.order_service.repository;

import com.khaiserulla.order_service.model.OutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    // The oldest 50 unsent events, so they go out in the order they happened
    List<OutboxEvent> findTop50ByPublishedAtIsNullOrderByCreatedAtAsc();
}