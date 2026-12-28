package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.shared.Money;

import java.util.Optional;

/**
 * Output port for the Paiement bounded context (authoritative owner of payment authorization, capture, void and refund).
 * Raw card PAN and CVV are strictly forbidden from crossing this boundary.
 */
public interface PaiementPort {

    record PaymentAuthorizationCommand(
            String requestId,
            OrderId orderId,
            String correlationId,
            Money amount,
            String paymentMethodToken,
            String idempotencyKey
    ) {}

    enum AuthorizationOutcome {
        AUTHORIZED,
        REJECTED,
        PENDING_OR_UNKNOWN
    }

    record PaymentAttemptResult(
            AuthorizationOutcome outcome,
            String paymentId,
            String reasonCode
    ) {
        public static PaymentAttemptResult authorized(String paymentId) {
            return new PaymentAttemptResult(AuthorizationOutcome.AUTHORIZED, paymentId, null);
        }

        public static PaymentAttemptResult rejected(String reasonCode) {
            return new PaymentAttemptResult(AuthorizationOutcome.REJECTED, null, reasonCode);
        }

        public static PaymentAttemptResult pendingOrUnknown(String reasonCode) {
            return new PaymentAttemptResult(AuthorizationOutcome.PENDING_OR_UNKNOWN, null, reasonCode);
        }
    }

    enum CompensationOutcome {
        COMPLETED,
        PENDING_OR_UNKNOWN
    }

    record CompensationAttemptResult(CompensationOutcome outcome, String reason) {
        public static CompensationAttemptResult completed() {
            return new CompensationAttemptResult(CompensationOutcome.COMPLETED, null);
        }

        public static CompensationAttemptResult pendingOrUnknown(String reason) {
            return new CompensationAttemptResult(CompensationOutcome.PENDING_OR_UNKNOWN, reason);
        }
    }

    record PaymentStatusSnapshot(
            String requestId,
            String paymentId,
            AuthorizationOutcome status,
            boolean captured,
            boolean voided,
            boolean refunded,
            String reasonCode
    ) {}

    PaymentAttemptResult authorizePayment(PaymentAuthorizationCommand command);

    CompensationAttemptResult voidAuthorization(String paymentId, OrderId orderId, String requestId, String correlationId);

    CompensationAttemptResult refundPayment(String paymentId, OrderId orderId, Money amount, String requestId, String correlationId);

    Optional<PaymentStatusSnapshot> findPaymentByRequestId(String requestId);
}
