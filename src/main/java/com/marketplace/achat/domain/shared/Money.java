package com.marketplace.achat.domain.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * Immutable monetary value object backed by {@link BigDecimal} and explicit ISO-4217 {@link Currency}.
 * Never uses binary floating-point types. Normalized to 2 decimal places (HALF_UP) so equality
 * remains consistent across in-memory calculations and NUMERIC(19,4) database round-trips.
 */
public final class Money {

    public static final int SCALE = 2;
    public static final RoundingMode ROUNDING_MODE = RoundingMode.HALF_UP;

    private final BigDecimal amount;
    private final Currency currency;

    private Money(BigDecimal amount, Currency currency) {
        if (amount == null) {
            throw new DomainRuleViolationException("Money amount must not be null");
        }
        if (currency == null) {
            throw new DomainRuleViolationException("Money currency must not be null");
        }
        this.amount = amount.setScale(SCALE, ROUNDING_MODE);
        this.currency = currency;
    }

    public static Money of(BigDecimal amount, Currency currency) {
        return new Money(amount, currency);
    }

    public static Money of(BigDecimal amount, String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            throw new DomainRuleViolationException("Currency code must not be blank");
        }
        try {
            return new Money(amount, Currency.getInstance(currencyCode.trim().toUpperCase()));
        } catch (IllegalArgumentException ex) {
            throw new DomainRuleViolationException("Unsupported ISO-4217 currency code: " + currencyCode);
        }
    }

    public static Money of(String amount, Currency currency) {
        if (amount == null || amount.isBlank()) {
            throw new DomainRuleViolationException("Money amount string must not be blank");
        }
        try {
            return of(new BigDecimal(amount.trim()), currency);
        } catch (NumberFormatException ex) {
            throw new DomainRuleViolationException("Invalid decimal amount: " + amount);
        }
    }

    public static Money of(String amount, String currencyCode) {
        if (amount == null || amount.isBlank()) {
            throw new DomainRuleViolationException("Money amount string must not be blank");
        }
        try {
            return of(new BigDecimal(amount.trim()), currencyCode);
        } catch (NumberFormatException ex) {
            throw new DomainRuleViolationException("Invalid decimal amount: " + amount);
        }
    }

    public static Money zero(Currency currency) {
        return new Money(BigDecimal.ZERO, currency);
    }

    public static Money zero(String currencyCode) {
        return of(BigDecimal.ZERO, currencyCode);
    }

    public BigDecimal amount() {
        return amount;
    }

    public Currency currency() {
        return currency;
    }

    public String currencyCode() {
        return currency.getCurrencyCode();
    }

    public Money add(Money other) {
        requireSameCurrency(other);
        return new Money(this.amount.add(other.amount), this.currency);
    }

    public Money subtract(Money other) {
        requireSameCurrency(other);
        return new Money(this.amount.subtract(other.amount), this.currency);
    }

    public Money multiply(int multiplier) {
        return new Money(this.amount.multiply(BigDecimal.valueOf(multiplier)), this.currency);
    }

    public boolean isNegative() {
        return amount.compareTo(BigDecimal.ZERO) < 0;
    }

    public boolean isZero() {
        return amount.compareTo(BigDecimal.ZERO) == 0;
    }

    public boolean isPositive() {
        return amount.compareTo(BigDecimal.ZERO) > 0;
    }

    public boolean isGreaterThan(Money other) {
        requireSameCurrency(other);
        return this.amount.compareTo(other.amount) > 0;
    }

    public Money requireNonNegative(String fieldName) {
        if (isNegative()) {
            throw new DomainRuleViolationException(fieldName + " must not be negative: " + amount);
        }
        return this;
    }

    public void requireSameCurrency(Money other) {
        if (other == null) {
            throw new DomainRuleViolationException("Other Money value must not be null");
        }
        if (!this.currency.equals(other.currency)) {
            throw new DomainRuleViolationException(
                    "Currency mismatch: " + this.currency.getCurrencyCode() + " vs " + other.currency.getCurrencyCode()
            );
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Money money)) return false;
        return amount.compareTo(money.amount) == 0 && currency.equals(money.currency);
    }

    @Override
    public int hashCode() {
        return Objects.hash(amount.stripTrailingZeros(), currency);
    }

    @Override
    public String toString() {
        return amount.toPlainString() + " " + currency.getCurrencyCode();
    }
}
