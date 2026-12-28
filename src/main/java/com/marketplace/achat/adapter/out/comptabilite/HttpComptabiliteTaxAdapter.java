package com.marketplace.achat.adapter.out.comptabilite;

import com.marketplace.achat.application.exception.ExternalDependencyException;
import com.marketplace.achat.application.port.out.ComptabiliteTaxPort;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * HTTP Anticorruption Layer (ACL) adapter for the external Comptabilite bounded context (POST /tax-calculations).
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.comptabilite.mode", havingValue = "http")
public class HttpComptabiliteTaxAdapter implements ComptabiliteTaxPort {

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;
    private final Bulkhead bulkhead;

    public HttpComptabiliteTaxAdapter(
            @Qualifier("comptabiliteRestClient") RestClient restClient,
            CircuitBreakerRegistry circuitBreakerRegistry,
            RetryRegistry retryRegistry,
            BulkheadRegistry bulkheadRegistry
    ) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("comptabilite");
        this.retry = retryRegistry.retry("comptabilite");
        this.bulkhead = bulkheadRegistry.bulkhead("comptabilite");
    }

    @Override
    public TaxCalculationResult calculateTaxes(TaxCalculationRequest request) {
        ExternalTaxRequest body = new ExternalTaxRequest(
                request.destinationAddress().country(),
                request.destinationAddress().postalCode(),
                request.currency().getCurrencyCode(),
                request.lines().stream()
                        .map(l -> new ExternalTaxLineInput(
                                l.productId().value(),
                                l.taxCategory(),
                                l.taxableBase().amount()
                        ))
                        .toList()
        );

        Supplier<TaxCalculationResult> supplier = () -> {
            ExternalTaxResponse response = restClient.post()
                    .uri("/tax-calculations")
                    .header("X-Correlation-Id", currentCorrelationId())
                    .body(body)
                    .retrieve()
                    .body(ExternalTaxResponse.class);
            if (response == null) {
                throw new ExternalDependencyException("Comptabilite", "Empty response from Comptabilite /tax-calculations");
            }
            Map<ProductId, CalculatedLineTax> map = new LinkedHashMap<>();
            for (ExternalTaxLineOutput line : response.lines()) {
                ProductId pid = ProductId.of(line.productId());
                map.put(pid, new CalculatedLineTax(pid, line.taxRate(), Money.of(line.taxAmount(), request.currency())));
            }
            return new TaxCalculationResult(response.calculationRef(), response.roundingPolicy(), map);
        };

        Supplier<TaxCalculationResult> decorated = Bulkhead.decorateSupplier(bulkhead,
                CircuitBreaker.decorateSupplier(circuitBreaker,
                        Retry.decorateSupplier(retry, supplier)));
        try {
            return decorated.get();
        } catch (ExternalDependencyException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ExternalDependencyException("Comptabilite", "Comptabilite tax service unavailable: " + ex.getMessage(), ex);
        }
    }

    private String currentCorrelationId() {
        String cid = MDC.get("correlationId");
        return cid != null ? cid : "";
    }

    public record ExternalTaxLineInput(String productId, String taxCategory, BigDecimal taxableBase) {}

    public record ExternalTaxRequest(String country, String postalCode, String currency, List<ExternalTaxLineInput> lines) {}

    public record ExternalTaxLineOutput(String productId, BigDecimal taxRate, BigDecimal taxAmount) {}

    public record ExternalTaxResponse(String calculationRef, String roundingPolicy, List<ExternalTaxLineOutput> lines) {}
}
