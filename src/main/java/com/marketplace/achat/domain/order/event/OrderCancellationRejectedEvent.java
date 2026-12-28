package com.marketplace.achat.domain.order.event;

import com.marketplace.achat.domain.shared.DomainEvent;

import java.time.Instant;
import java.util.UUID;

public record OrderCancellationRejectedEvent(
        UUID eventId,
        UUID aggregateId,
        String correlationId,
        String currentStatus,
        String reason,
        Instant occurredAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "OrderCancellationRejected";

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }
}
