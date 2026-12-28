package com.marketplace.achat.adapter.in.web.dto;

import com.marketplace.achat.application.dto.CheckoutOutcome;

import java.time.Instant;

public record CheckoutResponse(
        OrderResponse order,
        boolean asynchronousPending,
        boolean rejected,
        boolean idempotentReplay,
        String guestAccessToken,
        Instant guestAccessTokenExpiresAt,
        String message
) {
    public static CheckoutResponse from(CheckoutOutcome outcome) {
        return new CheckoutResponse(
                OrderResponse.from(outcome.order()),
                outcome.asynchronousPending(),
                outcome.rejected(),
                outcome.idempotentReplay(),
                outcome.guestAccessTokenOnce(),
                outcome.guestAccessTokenExpiresAt(),
                outcome.message()
        );
    }
}
