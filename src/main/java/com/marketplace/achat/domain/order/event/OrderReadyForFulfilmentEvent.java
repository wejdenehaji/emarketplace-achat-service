package com.marketplace.achat.domain.order.event;

import com.marketplace.achat.domain.shared.DomainEvent;

import java.time.Instant;
import java.util.UUID;

public record OrderReadyForFulfilmentEvent(
        UUID eventId,
        UUID aggregateId,
        String correlationId,
        String deliveryAddressSummary,
        int lineCount,
        Instant occurredAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "OrderReadyForFulfilment";

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }
}
