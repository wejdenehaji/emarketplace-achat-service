package com.marketplace.achat.adapter.out.vente;

import com.marketplace.achat.application.exception.ExternalDependencyException;
import com.marketplace.achat.application.port.out.VentePricingPort;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * HTTP Anticorruption Layer (ACL) adapter for the external Vente bounded context (POST /price-quotes).
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.vente.mode", havingValue = "http")
public class HttpVentePricingAdapter implements VentePricingPort {

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;
    private final Bulkhead bulkhead;

    public HttpVentePricingAdapter(
            @Qualifier("venteRestClient") RestClient restClient,
            CircuitBreakerRegistry circuitBreakerRegistry,
            RetryRegistry retryRegistry,
            BulkheadRegistry bulkheadRegistry
    ) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("vente");
        this.retry = retryRegistry.retry("vente");
        this.bulkhead = bulkheadRegistry.bulkhead("vente");
    }

    @Override
    public PriceQuoteResult requestQuote(PriceQuoteRequest request) {
        ExternalQuoteRequest body = new ExternalQuoteRequest(
                request.customerId() != null ? request.customerId().value().toString() : null,
                request.promotionCode(),
                request.lines().stream()
                        .map(l -> new ExternalQuoteLineInput(l.productId().value(), l.quantity().value()))
                        .toList()
        );

        Supplier<PriceQuoteResult> supplier = () -> {
            ExternalQuoteResponse response = restClient.post()
                    .uri("/price-quotes")
                    .header("X-Correlation-Id", currentCorrelationId())
                    .body(body)
                    .retrieve()
                    .body(ExternalQuoteResponse.class);
            if (response == null) {
                throw new ExternalDependencyException("Vente", "Empty response from Vente /price-quotes");
            }
            return toDomain(response);
        };

        Supplier<PriceQuoteResult> decorated = Bulkhead.decorateSupplier(bulkhead,
                CircuitBreaker.decorateSupplier(circuitBreaker,
                        Retry.decorateSupplier(retry, supplier)));
        try {
            return decorated.get();
        } catch (ExternalDependencyException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ExternalDependencyException("Vente", "Vente price quote service unavailable: " + ex.getMessage(), ex);
        }
    }

    private PriceQuoteResult toDomain(ExternalQuoteResponse response) {
        Currency currency = Currency.getInstance(response.currency());
        Map<ProductId, QuotedLinePrice> lines = new LinkedHashMap<>();
        for (ExternalQuotedLine line : response.lines()) {
            ProductId pid = ProductId.of(line.productId());
            lines.put(pid, new QuotedLinePrice(
                    pid,
                    Money.of(line.unitPrice(), currency),
                    Money.of(line.discountAmount() != null ? line.discountAmount() : BigDecimal.ZERO, currency)
            ));
        }
        Money deliveryCharge = Money.of(
                response.deliveryCharge() != null ? response.deliveryCharge() : BigDecimal.ZERO,
                currency
        );
        return new PriceQuoteResult(response.quoteId(), currency, lines, deliveryCharge, response.expiresAt());
    }

    private String currentCorrelationId() {
        String cid = MDC.get("correlationId");
        return cid != null ? cid : "";
    }

    public record ExternalQuoteLineInput(String productId, int quantity) {}

    public record ExternalQuoteRequest(String customerId, String promotionCode, List<ExternalQuoteLineInput> lines) {}

    public record ExternalQuotedLine(String productId, BigDecimal unitPrice, BigDecimal discountAmount) {}

    public record ExternalQuoteResponse(
            String quoteId,
            String currency,
            List<ExternalQuotedLine> lines,
            BigDecimal deliveryCharge,
            Instant expiresAt
    ) {}
}
