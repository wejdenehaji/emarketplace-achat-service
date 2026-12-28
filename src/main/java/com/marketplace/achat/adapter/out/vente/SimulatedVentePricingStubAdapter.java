package com.marketplace.achat.adapter.out.vente;

import com.marketplace.achat.adapter.out.article.SimulatedArticleCatalogStubAdapter;
import com.marketplace.achat.application.port.out.VentePricingPort;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SIMULATED LOCAL STUB ADAPTER for the external Vente bounded context (price & discount authority).
 * Active only when achat.integrations.vente.mode=simulated.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.vente.mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedVentePricingStubAdapter implements VentePricingPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatedVentePricingStubAdapter.class);
    private static final Currency EUR = Currency.getInstance("EUR");

    private final Clock clock;
    private final Map<ProductId, BigDecimal> unitPrices = new ConcurrentHashMap<>();
    private final AtomicBoolean forceExpiredQuotes = new AtomicBoolean(false);

    public SimulatedVentePricingStubAdapter(Clock clock) {
        this.clock = clock;
        resetDefaults();
        log.warn("[SIMULATED-STUB] VentePricingPort running in SIMULATED local stub mode (not a live Vente microservice)");
    }

    public final void resetDefaults() {
        unitPrices.clear();
        forceExpiredQuotes.set(false);
        unitPrices.put(ProductId.of(SimulatedArticleCatalogStubAdapter.PROD_LAPTOP), new BigDecimal("1000.00"));
        unitPrices.put(ProductId.of(SimulatedArticleCatalogStubAdapter.PROD_MOUSE), new BigDecimal("50.00"));
        unitPrices.put(ProductId.of(SimulatedArticleCatalogStubAdapter.PROD_BOOK), new BigDecimal("40.00"));
        unitPrices.put(ProductId.of(SimulatedArticleCatalogStubAdapter.PROD_OUT_OF_STOCK), new BigDecimal("120.00"));
        unitPrices.put(ProductId.of(SimulatedArticleCatalogStubAdapter.PROD_EXPIRED_QUOTE), new BigDecimal("250.00"));
    }

    public void setForceExpiredQuotes(boolean expired) {
        forceExpiredQuotes.set(expired);
    }

    @Override
    public PriceQuoteResult requestQuote(PriceQuoteRequest request) {
        boolean applyPromo10 = request.promotionCode() != null
                && request.promotionCode().trim().equalsIgnoreCase("WELCOME10");

        Map<ProductId, QuotedLinePrice> quotedLines = new LinkedHashMap<>();
        boolean containsExpiredTrigger = false;

        for (QuoteLineRequest line : request.lines()) {
            if (SimulatedArticleCatalogStubAdapter.PROD_EXPIRED_QUOTE.equals(line.productId().value())) {
                containsExpiredTrigger = true;
            }
            BigDecimal rawUnit = unitPrices.getOrDefault(line.productId(), new BigDecimal("25.00"));
            Money unitPrice = Money.of(rawUnit, EUR);
            Money gross = unitPrice.multiply(line.quantity().value());
            Money discount = applyPromo10
                    ? Money.of(gross.amount().multiply(new BigDecimal("0.10")).setScale(2, RoundingMode.HALF_UP), EUR)
                    : Money.zero(EUR);
            quotedLines.put(line.productId(), new QuotedLinePrice(line.productId(), unitPrice, discount));
        }

        Instant now = clock.instant();
        Instant expiresAt = (forceExpiredQuotes.get() || containsExpiredTrigger)
                ? now.minus(Duration.ofMinutes(5))
                : now.plus(Duration.ofMinutes(15));

        Money deliveryCharge = Money.of(new BigDecimal("5.00"), EUR);
        return new PriceQuoteResult(
                "QUOTE-SIM-" + UUID.randomUUID().toString().substring(0, 8),
                EUR,
                quotedLines,
                deliveryCharge,
                expiresAt
        );
    }
}
