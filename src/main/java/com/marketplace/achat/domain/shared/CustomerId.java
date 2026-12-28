package com.marketplace.achat.domain.shared;

import java.util.UUID;

public record CustomerId(UUID value) {

    public CustomerId {
        if (value == null) {
            throw new DomainRuleViolationException("CustomerId must not be null");
        }
    }

    public static CustomerId of(UUID value) {
        return new CustomerId(value);
    }

    public static CustomerId fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new DomainRuleViolationException("CustomerId string must not be blank");
        }
        try {
            return new CustomerId(UUID.fromString(raw.trim()));
        } catch (IllegalArgumentException ex) {
            throw new DomainRuleViolationException("Invalid CustomerId UUID: " + raw);
        }
    }
}
