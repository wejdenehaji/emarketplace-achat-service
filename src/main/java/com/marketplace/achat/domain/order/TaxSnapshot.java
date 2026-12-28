package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Immutable tax calculation snapshot supplied by the Comptabilite bounded context at checkout.
 */
public record TaxSnapshot(
        String calculationRef,
        BigDecimal taxRate,
        Money taxAmount
) {
    public TaxSnapshot {
        if (calculationRef == null || calculationRef.isBlank()) {
            throw new DomainRuleViolationException("TaxSnapshot calculationRef must not be blank");
        }
        calculationRef = calculationRef.trim();
        if (taxRate == null || taxRate.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("TaxSnapshot taxRate must be non-negative");
        }
        taxRate = taxRate.setScale(4, RoundingMode.HALF_UP);
        if (taxAmount == null) {
            throw new DomainRuleViolationException("TaxSnapshot taxAmount must not be null");
        }
        taxAmount.requireNonNegative("taxAmount");
    }
}
