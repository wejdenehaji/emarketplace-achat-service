package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Immutable purchase-time order line snapshot combining product, price, discount, and tax facts.
 */
public record OrderLine(
        OrderLineId id,
        ProductId productId,
        String productNameSnapshot,
        String productDescriptionSnapshot,
        Quantity quantity,
        Money unitPrice,
        Money discountAmount,
        BigDecimal taxRateSnapshot,
        Money taxAmount,
        Money lineTotal
) {
    public OrderLine {
        if (id == null) {
            throw new DomainRuleViolationException("OrderLineId must not be null");
        }
        if (productId == null) {
            throw new DomainRuleViolationException("OrderLine productId must not be null");
        }
        if (productNameSnapshot == null || productNameSnapshot.isBlank()) {
            throw new DomainRuleViolationException("OrderLine productNameSnapshot must not be blank");
        }
        productNameSnapshot = productNameSnapshot.trim();
        productDescriptionSnapshot = productDescriptionSnapshot == null ? "" : productDescriptionSnapshot.trim();
        if (quantity == null) {
            throw new DomainRuleViolationException("OrderLine quantity must not be null");
        }
        if (unitPrice == null || discountAmount == null || taxAmount == null || lineTotal == null) {
            throw new DomainRuleViolationException("OrderLine monetary fields must not be null");
        }
        unitPrice.requireNonNegative("unitPrice");
        discountAmount.requireNonNegative("discountAmount");
        taxAmount.requireNonNegative("taxAmount");
        lineTotal.requireNonNegative("lineTotal");
        unitPrice.requireSameCurrency(discountAmount);
        unitPrice.requireSameCurrency(taxAmount);
        unitPrice.requireSameCurrency(lineTotal);

        if (taxRateSnapshot == null || taxRateSnapshot.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainRuleViolationException("OrderLine taxRateSnapshot must be non-negative");
        }
        taxRateSnapshot = taxRateSnapshot.setScale(4, RoundingMode.HALF_UP);

        Money grossSubtotal = unitPrice.multiply(quantity.value());
        if (discountAmount.isGreaterThan(grossSubtotal)) {
            throw new DomainRuleViolationException(
                    "Line discount (" + discountAmount + ") cannot exceed gross subtotal (" + grossSubtotal + ")"
            );
        }
        Money expectedLineTotal = grossSubtotal.subtract(discountAmount).add(taxAmount);
        if (!expectedLineTotal.equals(lineTotal)) {
            throw new DomainRuleViolationException(
                    "OrderLine lineTotal invariant violated: expected " + expectedLineTotal + " but got " + lineTotal
            );
        }
    }

    public static OrderLine create(
            ProductId productId,
            String productNameSnapshot,
            String productDescriptionSnapshot,
            Quantity quantity,
            PriceSnapshot priceSnapshot,
            TaxSnapshot taxSnapshot
    ) {
        if (priceSnapshot == null || taxSnapshot == null) {
            throw new DomainRuleViolationException("PriceSnapshot and TaxSnapshot are required to build an OrderLine");
        }
        Money gross = priceSnapshot.unitPrice().multiply(quantity.value());
        Money computedTotal = gross.subtract(priceSnapshot.discountAmount()).add(taxSnapshot.taxAmount());
        return new OrderLine(
                OrderLineId.newId(),
                productId,
                productNameSnapshot,
                productDescriptionSnapshot,
                quantity,
                priceSnapshot.unitPrice(),
                priceSnapshot.discountAmount(),
                taxSnapshot.taxRate(),
                taxSnapshot.taxAmount(),
                computedTotal
        );
    }

    public Money grossSubtotal() {
        return unitPrice.multiply(quantity.value());
    }
}
