package com.marketplace.achat.domain.order.event;

import com.marketplace.achat.domain.shared.DomainEvent;

import java.time.Instant;
import java.util.UUID;

public record OrderCancellationRequestedEvent(
        UUID eventId,
        UUID aggregateId,
        String correlationId,
        String reason,
        String reservationId,
        String paymentId,
        boolean stockReleaseRequired,
        boolean paymentVoidRequired,
        boolean paymentRefundRequired,
        Instant occurredAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "OrderCancellationRequested";

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }
}
