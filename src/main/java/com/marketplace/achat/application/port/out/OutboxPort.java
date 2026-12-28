package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.shared.DomainEvent;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OutboxPort {

    void enqueue(DomainEvent event, String causationId);

    default void enqueueAll(List<DomainEvent> events, String causationId) {
        if (events == null) return;
        for (DomainEvent event : events) {
            enqueue(event, causationId);
        }
    }

    long countUnpublished();

    Optional<Instant> findOldestUnpublishedOccurredAt();
}
