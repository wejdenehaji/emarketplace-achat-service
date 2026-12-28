package com.marketplace.achat.adapter.out.livraison;

import com.marketplace.achat.application.port.out.LivraisonFulfilmentPort;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.function.Supplier;

/**
 * HTTP Anticorruption Layer (ACL) adapter for the external Livraison bounded context (POST /fulfilment-orders).
 * Outages never roll back a CONFIRMED order; they return PENDING_RETRY for idempotent reconciliation.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.livraison.mode", havingValue = "http")
public class HttpLivraisonFulfilmentAdapter implements LivraisonFulfilmentPort {

    private static final Logger log = LoggerFactory.getLogger(HttpLivraisonFulfilmentAdapter.class);

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;

    public HttpLivraisonFulfilmentAdapter(
            @Qualifier("livraisonRestClient") RestClient restClient,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry
    ) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("livraison");
        this.bulkhead = bulkheadRegistry.bulkhead("livraison");
    }

    @Override
    public FulfilmentHandoffResult handoffOrder(FulfilmentHandoffCommand command) {
        ExternalFulfilmentRequest body = new ExternalFulfilmentRequest(
                command.requestId(),
                command.orderId().value().toString(),
                command.correlationId(),
                command.buyerSnapshot().fullName(),
                command.buyerSnapshot().phone(),
                command.deliveryAddressSnapshot().formattedSummary(),
                command.lines().stream()
                        .map(l -> new ExternalFulfilmentLine(l.productId().value(), l.productNameSnapshot(), l.quantity().value()))
                        .toList()
        );

        Supplier<FulfilmentHandoffResult> supplier = () -> {
            ExternalFulfilmentResponse response = restClient.post()
                    .uri("/fulfilment-orders")
                    .header("Idempotency-Key", command.requestId())
                    .header("X-Correlation-Id", command.correlationId())
                    .body(body)
                    .retrieve()
                    .body(ExternalFulfilmentResponse.class);
            if (response != null && "ACCEPTED".equalsIgnoreCase(response.status())) {
                return FulfilmentHandoffResult.accepted(response.fulfilmentRef());
            }
            return FulfilmentHandoffResult.pendingRetry("Livraison rejected or empty response");
        };

        try {
            return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(circuitBreaker, supplier)).get();
        } catch (RuntimeException ex) {
            log.warn("Livraison handoff failed/unavailable for orderId={}: {}", command.orderId().value(), ex.getMessage());
            return FulfilmentHandoffResult.pendingRetry(ex.getMessage());
        }
    }

    public record ExternalFulfilmentLine(String productId, String productName, int quantity) {}

    public record ExternalFulfilmentRequest(
            String requestId,
            String orderId,
            String correlationId,
            String recipientName,
            String recipientPhone,
            String deliveryAddress,
            List<ExternalFulfilmentLine> lines
    ) {}

    public record ExternalFulfilmentResponse(String fulfilmentRef, String status) {}
}
