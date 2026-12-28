package com.marketplace.achat.adapter.out.paiement;

import com.marketplace.achat.application.port.out.PaiementPort;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.shared.Money;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * HTTP Anticorruption Layer (ACL) adapter for the external Paiement bounded context.
 * STRICT FINANCIAL SAFETY RULE: Never blindly retries payment authorization, void, or refund.
 * Any network/read timeout returns PENDING_OR_UNKNOWN so reconciliation queries GET /payment-authorizations/by-request/{requestId}.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.paiement.mode", havingValue = "http")
public class HttpPaiementAdapter implements PaiementPort {

    private static final Logger log = LoggerFactory.getLogger(HttpPaiementAdapter.class);

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;

    public HttpPaiementAdapter(
            @Qualifier("paiementRestClient") RestClient restClient,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry
    ) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("paiement");
        this.bulkhead = bulkheadRegistry.bulkhead("paiement");
    }

    @Override
    public PaymentAttemptResult authorizePayment(PaymentAuthorizationCommand command) {
        ExternalAuthRequest body = new ExternalAuthRequest(
                command.requestId(),
                command.orderId().value().toString(),
                command.amount().amount(),
                command.amount().currencyCode(),
                command.paymentMethodToken()
        );

        Supplier<PaymentAttemptResult> supplier = () -> {
            ExternalAuthResponse response = restClient.post()
                    .uri("/payment-authorizations")
                    .header("Idempotency-Key", command.idempotencyKey())
                    .header("X-Correlation-Id", command.correlationId())
                    .body(body)
                    .retrieve()
                    .body(ExternalAuthResponse.class);
            if (response == null) {
                return PaymentAttemptResult.pendingOrUnknown("EMPTY_RESPONSE");
            }
            return switch (response.status().toUpperCase()) {
                case "AUTHORIZED" -> PaymentAttemptResult.authorized(response.paymentId());
                case "REJECTED" -> PaymentAttemptResult.rejected(response.reasonCode());
                default -> PaymentAttemptResult.pendingOrUnknown("ASYNC_" + response.status());
            };
        };

        try {
            return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(circuitBreaker, supplier)).get();
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode() == HttpStatus.PAYMENT_REQUIRED || ex.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY) {
                return PaymentAttemptResult.rejected("DECLINED_" + ex.getStatusCode().value());
            }
            log.warn("Paiement client error for orderId={}: {}", command.orderId().value(), ex.getMessage());
            return PaymentAttemptResult.pendingOrUnknown("HTTP_" + ex.getStatusCode().value());
        } catch (RuntimeException ex) {
            // Timeout / connection reset / circuit open: outcome is UNKNOWN, never assumed failed!
            log.warn("Paiement authorization timeout/uncertain for orderId={}: {}", command.orderId().value(), ex.getMessage());
            return PaymentAttemptResult.pendingOrUnknown("TIMEOUT_OR_UNAVAILABLE");
        }
    }

    @Override
    public CompensationAttemptResult voidAuthorization(String paymentId, OrderId orderId, String requestId, String correlationId) {
        Supplier<CompensationAttemptResult> supplier = () -> {
            restClient.post()
                    .uri("/payments/{id}/void", paymentId)
                    .header("Idempotency-Key", requestId)
                    .header("X-Correlation-Id", correlationId)
                    .body(Map.of("orderId", orderId.value().toString(), "requestId", requestId))
                    .retrieve()
                    .toBodilessEntity();
            return CompensationAttemptResult.completed();
        };
        try {
            return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(circuitBreaker, supplier)).get();
        } catch (RuntimeException ex) {
            log.warn("Paiement voidAuthorization uncertain/failed for paymentId={}: {}", paymentId, ex.getMessage());
            return CompensationAttemptResult.pendingOrUnknown(ex.getMessage());
        }
    }

    @Override
    public CompensationAttemptResult refundPayment(String paymentId, OrderId orderId, Money amount, String requestId, String correlationId) {
        Supplier<CompensationAttemptResult> supplier = () -> {
            restClient.post()
                    .uri("/payments/{id}/refund", paymentId)
                    .header("Idempotency-Key", requestId)
                    .header("X-Correlation-Id", correlationId)
                    .body(Map.of(
                            "orderId", orderId.value().toString(),
                            "requestId", requestId,
                            "amount", amount.amount(),
                            "currency", amount.currencyCode()
                    ))
                    .retrieve()
                    .toBodilessEntity();
            return CompensationAttemptResult.completed();
        };
        try {
            return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(circuitBreaker, supplier)).get();
        } catch (RuntimeException ex) {
            log.warn("Paiement refundPayment uncertain/failed for paymentId={}: {}", paymentId, ex.getMessage());
            return CompensationAttemptResult.pendingOrUnknown(ex.getMessage());
        }
    }

    @Override
    public Optional<PaymentStatusSnapshot> findPaymentByRequestId(String requestId) {
        try {
            ExternalAuthResponse response = restClient.get()
                    .uri("/payment-authorizations/by-request/{requestId}", requestId)
                    .retrieve()
                    .body(ExternalAuthResponse.class);
            if (response == null) {
                return Optional.empty();
            }
            AuthorizationOutcome outcome = switch (response.status().toUpperCase()) {
                case "AUTHORIZED", "CAPTURED" -> AuthorizationOutcome.AUTHORIZED;
                case "REJECTED" -> AuthorizationOutcome.REJECTED;
                default -> AuthorizationOutcome.PENDING_OR_UNKNOWN;
            };
            return Optional.of(new PaymentStatusSnapshot(
                    requestId,
                    response.paymentId(),
                    outcome,
                    "CAPTURED".equalsIgnoreCase(response.status()),
                    "VOIDED".equalsIgnoreCase(response.status()),
                    "REFUNDED".equalsIgnoreCase(response.status()),
                    response.reasonCode()
            ));
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode() == HttpStatus.NOT_FOUND) {
                return Optional.empty();
            }
            throw ex;
        }
    }

    public record ExternalAuthRequest(
            String requestId,
            String orderId,
            BigDecimal amount,
            String currency,
            String paymentMethodToken
    ) {}

    public record ExternalAuthResponse(
            String paymentId,
            String status,
            String reasonCode
    ) {}
}
