package com.marketplace.achat.domain.shared;

public record Quantity(int value) {

    public static final int MIN_VALUE = 1;
    public static final int MAX_VALUE = 1000;

    public Quantity {
        if (value < MIN_VALUE) {
            throw new DomainRuleViolationException("Quantity must be strictly positive (minimum " + MIN_VALUE + "), got: " + value);
        }
        if (value > MAX_VALUE) {
            throw new DomainRuleViolationException("Quantity exceeds maximum allowed per line (" + MAX_VALUE + "), got: " + value);
        }
    }

    public static Quantity of(int value) {
        return new Quantity(value);
    }

    public Quantity add(Quantity other) {
        if (other == null) {
            throw new DomainRuleViolationException("Quantity to add must not be null");
        }
        return new Quantity(Math.addExact(this.value, other.value));
    }
}
