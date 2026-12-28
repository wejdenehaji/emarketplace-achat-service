package com.marketplace.achat.application.port.in;

import com.marketplace.achat.domain.order.OrderId;

import java.time.Instant;
import java.util.UUID;

public interface HandleSagaEventUseCase {

    void handleStockReserved(UUID eventId, OrderId orderId, String reservationId, String correlationId, Instant occurredAt);

    void handleStockReservationRejected(UUID eventId, OrderId orderId, String reason, String correlationId, Instant occurredAt);

    void handlePaymentAuthorized(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt);

    void handlePaymentRejected(UUID eventId, OrderId orderId, String reason, String correlationId, Instant occurredAt);

    void handlePaymentCaptured(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt);

    void handlePaymentVoided(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt);

    void handleRefundCompleted(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt);

    void handleFulfilmentAccepted(UUID eventId, OrderId orderId, String fulfilmentRef, String correlationId, Instant occurredAt);

    void handleFulfilmentStarted(UUID eventId, OrderId orderId, String fulfilmentRef, String correlationId, Instant occurredAt);
}
