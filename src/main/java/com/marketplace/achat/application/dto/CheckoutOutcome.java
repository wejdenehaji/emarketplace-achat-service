package com.marketplace.achat.application.dto;

import java.time.Instant;

public record CheckoutOutcome(
        OrderView order,
        boolean asynchronousPending,
        boolean rejected,
        boolean idempotentReplay,
        String guestAccessTokenOnce,
        Instant guestAccessTokenExpiresAt,
        String message
) {}
