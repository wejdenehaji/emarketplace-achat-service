package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;

import java.util.UUID;

public record OrderLineId(UUID value) {

    public OrderLineId {
        if (value == null) {
            throw new DomainRuleViolationException("OrderLineId must not be null");
        }
    }

    public static OrderLineId newId() {
        return new OrderLineId(UUID.randomUUID());
    }

    public static OrderLineId of(UUID value) {
        return new OrderLineId(value);
    }
}
