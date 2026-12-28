package com.marketplace.achat.adapter.in.web.dto;

import com.marketplace.achat.application.dto.CancellationOutcome;
import com.marketplace.achat.domain.order.OrderStatus;

import java.util.UUID;

public record CancellationResponse(
        UUID orderId,
        OrderStatus orderStatus,
        CancellationOutcome.ResultType outcome,
        String message
) {
    public static CancellationResponse from(CancellationOutcome outcome) {
        return new CancellationResponse(
                outcome.orderId(),
                outcome.orderStatus(),
                outcome.resultType(),
                outcome.message()
        );
    }
}
