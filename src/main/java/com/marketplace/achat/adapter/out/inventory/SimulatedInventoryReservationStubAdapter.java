package com.marketplace.achat.adapter.out.inventory;

import com.marketplace.achat.adapter.out.article.SimulatedArticleCatalogStubAdapter;
import com.marketplace.achat.application.port.out.InventoryReservationPort;
import com.marketplace.achat.domain.order.OrderId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SIMULATED LOCAL STUB ADAPTER for the external Inventory/Stock bounded context.
 * Active only when achat.integrations.inventory.mode=simulated.
 * Tracks stateful reservations and releases in memory so Saga compensation and timeout reconciliation work realistically.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.inventory.mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedInventoryReservationStubAdapter implements InventoryReservationPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatedInventoryReservationStubAdapter.class);

    private final Clock clock;
    private final Map<String, ReservationStatusSnapshot> reservationsByRequestId = new ConcurrentHashMap<>();
    private final Set<String> releasedReservationIds = ConcurrentHashMap.newKeySet();
    private final Set<String> outOfStockProductIds = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean simulateReservationTimeout = new AtomicBoolean(false);

    public SimulatedInventoryReservationStubAdapter(Clock clock) {
        this.clock = clock;
        resetDefaults();
        log.warn("[SIMULATED-STUB] InventoryReservationPort running in SIMULATED local stub mode (not a live Inventory microservice)");
    }

    public final void resetDefaults() {
        reservationsByRequestId.clear();
        releasedReservationIds.clear();
        outOfStockProductIds.clear();
        outOfStockProductIds.add(SimulatedArticleCatalogStubAdapter.PROD_OUT_OF_STOCK);
        simulateReservationTimeout.set(false);
    }

    public void setSimulateReservationTimeout(boolean simulate) {
        simulateReservationTimeout.set(simulate);
    }

    public boolean isReservationReleased(String reservationId) {
        return reservationId != null && releasedReservationIds.contains(reservationId);
    }

    @Override
    public ReservationAttemptResult reserveStock(StockReservationCommand command) {
        ReservationStatusSnapshot existing = reservationsByRequestId.get(command.requestId());
        if (existing != null) {
            return existing.status() == ReservationOutcome.RESERVED
                    ? ReservationAttemptResult.reserved(existing.reservationId(), clock.instant().plus(command.ttl()))
                    : ReservationAttemptResult.rejected(existing.reason());
        }

        for (ReservationItem item : command.items()) {
            if (outOfStockProductIds.contains(item.productId().value()) || item.quantity().value() > 500) {
                String reason = "INSUFFICIENT_STOCK for product " + item.productId().value();
                reservationsByRequestId.put(
                        command.requestId(),
                        new ReservationStatusSnapshot(command.requestId(), null, ReservationOutcome.REJECTED, reason)
                );
                return ReservationAttemptResult.rejected(reason);
            }
        }

        String reservationId = "RES-SIM-" + UUID.randomUUID().toString().substring(0, 8);
        reservationsByRequestId.put(
                command.requestId(),
                new ReservationStatusSnapshot(command.requestId(), reservationId, ReservationOutcome.RESERVED, null)
        );

        if (simulateReservationTimeout.get()) {
            // Simulates Inventory committing the reservation before the HTTP response timed out
            log.warn("[SIMULATED-STUB] Simulating Inventory timeout after committing reservationId={}", reservationId);
            return ReservationAttemptResult.pendingOrUnknown("SIMULATED_INVENTORY_READ_TIMEOUT");
        }

        return ReservationAttemptResult.reserved(reservationId, clock.instant().plus(command.ttl()));
    }

    @Override
    public ReleaseAttemptResult releaseReservation(String reservationId, OrderId orderId, String requestId, String correlationId) {
        releasedReservationIds.add(reservationId);
        log.info("[SIMULATED-STUB] Released stock reservationId={} for orderId={}", reservationId, orderId.value());
        return ReleaseAttemptResult.released();
    }

    @Override
    public Optional<ReservationStatusSnapshot> findReservationByRequestId(String requestId) {
        return Optional.ofNullable(reservationsByRequestId.get(requestId));
    }
}
