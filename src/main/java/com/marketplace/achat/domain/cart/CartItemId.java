package com.marketplace.achat.domain.cart;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;

import java.util.UUID;

public record CartItemId(UUID value) {

    public CartItemId {
        if (value == null) {
            throw new DomainRuleViolationException("CartItemId must not be null");
        }
    }

    public static CartItemId newId() {
        return new CartItemId(UUID.randomUUID());
    }

    public static CartItemId of(UUID value) {
        return new CartItemId(value);
    }
}
