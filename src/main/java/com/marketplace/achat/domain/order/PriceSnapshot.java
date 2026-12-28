package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.Money;

/**
 * Immutable commercial price snapshot supplied by the Vente bounded context at checkout.
 */
public record PriceSnapshot(
        String quoteId,
        Money unitPrice,
        Money discountAmount
) {
    public PriceSnapshot {
        if (quoteId == null || quoteId.isBlank()) {
            throw new DomainRuleViolationException("PriceSnapshot quoteId must not be blank");
        }
        quoteId = quoteId.trim();
        if (unitPrice == null) {
            throw new DomainRuleViolationException("PriceSnapshot unitPrice must not be null");
        }
        if (discountAmount == null) {
            throw new DomainRuleViolationException("PriceSnapshot discountAmount must not be null");
        }
        unitPrice.requireNonNegative("unitPrice");
        discountAmount.requireNonNegative("discountAmount");
        unitPrice.requireSameCurrency(discountAmount);
    }
}
