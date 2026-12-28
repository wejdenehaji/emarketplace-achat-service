package com.marketplace.achat.adapter.in.web.dto;

import com.marketplace.achat.application.dto.CartView;
import com.marketplace.achat.domain.cart.CartStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CartResponse(
        UUID cartId,
        UUID customerId,
        String guestSessionRef,
        CartStatus status,
        List<CartItemResponse> items,
        boolean indicativePricingAvailable,
        String currency,
        BigDecimal indicativeSubtotal,
        String priceDisclaimer,
        Instant createdAt,
        Instant updatedAt,
        Instant expiresAt
) {
    public record CartItemResponse(
            UUID itemId,
            String productId,
            String productName,
            int quantity,
            BigDecimal indicativeUnitPrice,
            BigDecimal indicativeLineSubtotal
    ) {}

    public static CartResponse from(CartView view) {
        return new CartResponse(
                view.cartId(),
                view.customerId(),
                view.guestSessionRef(),
                view.status(),
                view.items().stream()
                        .map(i -> new CartItemResponse(
                                i.itemId(),
                                i.productId(),
                                i.productName(),
                                i.quantity(),
                                i.indicativeUnitPrice(),
                                i.indicativeLineSubtotal()
                        ))
                        .toList(),
                view.indicativePricingAvailable(),
                view.currency(),
                view.indicativeSubtotal(),
                view.priceDisclaimer(),
                view.createdAt(),
                view.updatedAt(),
                view.expiresAt()
        );
    }
}
