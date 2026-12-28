package com.marketplace.achat.application.dto;

import com.marketplace.achat.domain.cart.CartStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CartView(
        UUID cartId,
        UUID customerId,
        String guestSessionRef,
        CartStatus status,
        List<CartItemView> items,
        boolean indicativePricingAvailable,
        String currency,
        BigDecimal indicativeSubtotal,
        String priceDisclaimer,
        Instant createdAt,
        Instant updatedAt,
        Instant expiresAt
) {
    public record CartItemView(
            UUID itemId,
            String productId,
            String productName,
            int quantity,
            BigDecimal indicativeUnitPrice,
            BigDecimal indicativeLineSubtotal
    ) {}
}
