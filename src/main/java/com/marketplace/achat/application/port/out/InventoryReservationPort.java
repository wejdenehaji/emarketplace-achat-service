package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Output port for the Inventory/Stock bounded context (authoritative owner of stock & reservations).
 */
public interface InventoryReservationPort {

    record ReservationItem(ProductId productId, Quantity quantity) {}

    record StockReservationCommand(
            String requestId,
            OrderId orderId,
            String correlationId,
            List<ReservationItem> items,
            Duration ttl
    ) {}

    enum ReservationOutcome {
        RESERVED,
        REJECTED,
        PENDING_OR_UNKNOWN
    }

    record ReservationAttemptResult(
            ReservationOutcome outcome,
            String reservationId,
            Instant expiresAt,
            String reason
    ) {
        public static ReservationAttemptResult reserved(String reservationId, Instant expiresAt) {
            return new ReservationAttemptResult(ReservationOutcome.RESERVED, reservationId, expiresAt, null);
        }

        public static ReservationAttemptResult rejected(String reason) {
            return new ReservationAttemptResult(ReservationOutcome.REJECTED, null, null, reason);
        }

        public static ReservationAttemptResult pendingOrUnknown(String reason) {
            return new ReservationAttemptResult(ReservationOutcome.PENDING_OR_UNKNOWN, null, null, reason);
        }
    }

    enum ReleaseOutcome {
        RELEASED,
        PENDING_OR_UNKNOWN
    }

    record ReleaseAttemptResult(ReleaseOutcome outcome, String reason) {
        public static ReleaseAttemptResult released() {
            return new ReleaseAttemptResult(ReleaseOutcome.RELEASED, null);
        }

        public static ReleaseAttemptResult pendingOrUnknown(String reason) {
            return new ReleaseAttemptResult(ReleaseOutcome.PENDING_OR_UNKNOWN, reason);
        }
    }

    record ReservationStatusSnapshot(
            String requestId,
            String reservationId,
            ReservationOutcome status,
            String reason
    ) {}

    ReservationAttemptResult reserveStock(StockReservationCommand command);

    ReleaseAttemptResult releaseReservation(String reservationId, OrderId orderId, String requestId, String correlationId);

    Optional<ReservationStatusSnapshot> findReservationByRequestId(String requestId);
}
