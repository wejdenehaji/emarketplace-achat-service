package com.marketplace.achat.domain.shared;

public record ProductId(String value) {

    public static final int MAX_LENGTH = 64;

    public ProductId {
        if (value == null || value.isBlank()) {
            throw new DomainRuleViolationException("ProductId must not be blank");
        }
        value = value.trim();
        if (value.length() > MAX_LENGTH) {
            throw new DomainRuleViolationException("ProductId length exceeds " + MAX_LENGTH);
        }
    }

    public static ProductId of(String value) {
        return new ProductId(value);
    }
}
