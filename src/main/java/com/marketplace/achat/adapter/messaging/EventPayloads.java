package com.marketplace.achat.adapter.messaging;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Inbound and outbound Kafka integration event payload schemas.
 */
public final class EventPayloads {

    private EventPayloads() {}

    // ---- Inbound payloads consumed by Achat ----

    public record StockReservedPayload(UUID orderId, String reservationId) {}

    public record StockReservationRejectedPayload(UUID orderId, String reason) {}

    public record PaymentAuthorizedPayload(UUID orderId, String paymentId) {}

    public record PaymentRejectedPayload(UUID orderId, String reason) {}

    public record PaymentCapturedPayload(UUID orderId, String paymentId, BigDecimal amount, String currency) {}

    public record PaymentVoidedPayload(UUID orderId, String paymentId) {}

    public record RefundCompletedPayload(UUID orderId, String paymentId, BigDecimal amount, String currency) {}

    public record FulfilmentAcceptedPayload(UUID orderId, String fulfilmentRef) {}

    public record FulfilmentStartedPayload(UUID orderId, String fulfilmentRef) {}
}
