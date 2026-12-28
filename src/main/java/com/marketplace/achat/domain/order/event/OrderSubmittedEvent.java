package com.marketplace.achat.domain.order.event;

import com.marketplace.achat.domain.shared.DomainEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderSubmittedEvent(
        UUID eventId,
        UUID aggregateId,
        String correlationId,
        UUID customerId,
        BigDecimal grandTotal,
        String currency,
        int lineCount,
        Instant occurredAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "OrderSubmitted";

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }
}
