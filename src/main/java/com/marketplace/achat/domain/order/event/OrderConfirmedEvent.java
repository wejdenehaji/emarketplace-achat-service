package com.marketplace.achat.domain.order.event;

import com.marketplace.achat.domain.shared.DomainEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderConfirmedEvent(
        UUID eventId,
        UUID aggregateId,
        String correlationId,
        UUID customerId,
        String reservationId,
        String paymentId,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal taxTotal,
        BigDecimal deliveryCharge,
        BigDecimal grandTotal,
        String currency,
        Instant occurredAt
) implements DomainEvent {

    public static final String EVENT_TYPE = "OrderConfirmed";

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }
}
