package com.marketplace.achat.domain.cart;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;

import java.util.UUID;

public record CartId(UUID value) {

    public CartId {
        if (value == null) {
            throw new DomainRuleViolationException("CartId must not be null");
        }
    }

    public static CartId newId() {
        return new CartId(UUID.randomUUID());
    }

    public static CartId of(UUID value) {
        return new CartId(value);
    }
}
