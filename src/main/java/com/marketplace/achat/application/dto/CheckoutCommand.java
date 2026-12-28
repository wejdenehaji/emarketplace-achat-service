package com.marketplace.achat.application.dto;

import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;

public record CheckoutCommand(
        CartId cartId,
        String idempotencyKey,
        String correlationId,
        BuyerSnapshot buyerSnapshot,
        AddressSnapshot deliveryAddressSnapshot,
        String paymentMethodToken,
        String promotionCode,
        AuthenticatedBuyer actor
) {}
