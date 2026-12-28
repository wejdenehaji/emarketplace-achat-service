package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;

import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Map;

/**
 * Output port for the Vente bounded context (upstream price quote and discount authority).
 */
public interface VentePricingPort {

    record QuoteLineRequest(ProductId productId, Quantity quantity) {}

    record PriceQuoteRequest(
            List<QuoteLineRequest> lines,
            CustomerId customerId,
            String promotionCode
    ) {}

    record QuotedLinePrice(
            ProductId productId,
            Money unitPrice,
            Money discountAmount
    ) {}

    record PriceQuoteResult(
            String quoteId,
            Currency currency,
            Map<ProductId, QuotedLinePrice> linePrices,
            Money deliveryCharge,
            Instant expiresAt
    ) {
        public boolean isValidAt(Instant now) {
            return expiresAt != null && expiresAt.isAfter(now);
        }
    }

    PriceQuoteResult requestQuote(PriceQuoteRequest request);
}
