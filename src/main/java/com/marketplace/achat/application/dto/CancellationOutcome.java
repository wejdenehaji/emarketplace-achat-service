package com.marketplace.achat.application.dto;

import com.marketplace.achat.domain.order.OrderStatus;

import java.util.UUID;

public record CancellationOutcome(
        UUID orderId,
        OrderStatus orderStatus,
        ResultType resultType,
        String message
) {
    public enum ResultType {
        CANCELLED,
        CANCELLATION_PENDING,
        REJECTED_PAST_BOUNDARY
    }
}
