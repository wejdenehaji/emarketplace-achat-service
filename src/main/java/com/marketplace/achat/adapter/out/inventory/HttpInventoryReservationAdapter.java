package com.marketplace.achat.adapter.out.inventory;

import com.marketplace.achat.application.port.out.InventoryReservationPort;
import com.marketplace.achat.domain.order.OrderId;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * HTTP Anticorruption Layer (ACL) adapter for the external Inventory bounded context.
 * Never blindly retries stock reservation on timeout: timeouts return PENDING_OR_UNKNOWN so
 * WorkflowReconciliationService queries GET /reservations/by-request/{requestId} first.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.inventory.mode", havingValue = "http")
public class HttpInventoryReservationAdapter implements InventoryReservationPort {

    private static final Logger log = LoggerFactory.getLogger(HttpInventoryReservationAdapter.class);

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;

    public HttpInventoryReservationAdapter(
            @Qualifier("inventoryRestClient") RestClient restClient,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry
    ) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("inventory");
        this.bulkhead = bulkheadRegistry.bulkhead("inventory");
    }

    @Override
    public ReservationAttemptResult reserveStock(StockReservationCommand command) {
        ExternalReserveRequest body = new ExternalReserveRequest(
                command.requestId(),
                command.orderId().value().toString(),
                command.ttl().toSeconds(),
                command.items().stream()
                        .map(i -> new ExternalReserveItem(i.productId().value(), i.quantity().value()))
                        .toList()
        );

        Supplier<ReservationAttemptResult> supplier = () -> {
            ExternalReserveResponse response = restClient.post()
                    .uri("/reservations")
                    .header("Idempotency-Key", command.requestId())
                    .header("X-Correlation-Id", command.correlationId())
                    .body(body)
                    .retrieve()
                    .body(ExternalReserveResponse.class);
            if (response == null) {
                return ReservationAttemptResult.pendingOrUnknown("Empty Inventory response");
            }
            return switch (response.status().toUpperCase()) {
                case "RESERVED" -> ReservationAttemptResult.reserved(response.reservationId(), response.expiresAt());
                case "REJECTED" -> ReservationAttemptResult.rejected(response.reason());
                default -> ReservationAttemptResult.pendingOrUnknown("Async Inventory status: " + response.status());
            };
        };

        try {
            return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(circuitBreaker, supplier)).get();
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode() == HttpStatus.CONFLICT || ex.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY) {
                return ReservationAttemptResult.rejected("Inventory rejected reservation: " + ex.getStatusCode());
            }
            log.warn("Inventory client error during reserveStock for orderId={}: {}", command.orderId().value(), ex.getMessage());
            return ReservationAttemptResult.pendingOrUnknown(ex.getMessage());
        } catch (RuntimeException ex) {
            // Timeout / network / circuit-open -> unknown outcome (NOT assumed rejected!)
            log.warn("Inventory reserveStock uncertain/timeout for orderId={}: {}", command.orderId().value(), ex.getMessage());
            return ReservationAttemptResult.pendingOrUnknown(ex.getMessage());
        }
    }

    @Override
    public ReleaseAttemptResult releaseReservation(String reservationId, OrderId orderId, String requestId, String correlationId) {
        Supplier<ReleaseAttemptResult> supplier = () -> {
            restClient.post()
                    .uri("/reservations/{id}/release", reservationId)
                    .header("Idempotency-Key", requestId)
                    .header("X-Correlation-Id", correlationId)
                    .body(Map.of("orderId", orderId.value().toString(), "requestId", requestId))
                    .retrieve()
                    .toBodilessEntity();
            return ReleaseAttemptResult.released();
        };
        try {
            return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(circuitBreaker, supplier)).get();
        } catch (RuntimeException ex) {
            log.warn("Inventory releaseReservation failed/timed out for reservationId={}: {}", reservationId, ex.getMessage());
            return ReleaseAttemptResult.pendingOrUnknown(ex.getMessage());
        }
    }

    @Override
    public Optional<ReservationStatusSnapshot> findReservationByRequestId(String requestId) {
        try {
            ExternalReserveResponse response = restClient.get()
                    .uri("/reservations/by-request/{requestId}", requestId)
                    .retrieve()
                    .body(ExternalReserveResponse.class);
            if (response == null) {
                return Optional.empty();
            }
            ReservationOutcome outcome = switch (response.status().toUpperCase()) {
                case "RESERVED" -> ReservationOutcome.RESERVED;
                case "REJECTED" -> ReservationOutcome.REJECTED;
                default -> ReservationOutcome.PENDING_OR_UNKNOWN;
            };
            return Optional.of(new ReservationStatusSnapshot(requestId, response.reservationId(), outcome, response.reason()));
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode() == HttpStatus.NOT_FOUND) {
                return Optional.empty();
            }
            throw ex;
        }
    }

    public record ExternalReserveItem(String productId, int quantity) {}

    public record ExternalReserveRequest(String requestId, String orderId, long ttlSeconds, List<ExternalReserveItem> items) {}

    public record ExternalReserveResponse(String reservationId, String status, String reason, Instant expiresAt) {}
}
