package com.marketplace.achat.adapter.out.paiement;

import com.marketplace.achat.application.port.out.PaiementPort;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.shared.Money;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SIMULATED LOCAL STUB ADAPTER for the external Paiement bounded context.
 * Active only when achat.integrations.paiement.mode=simulated.
 * Never pretends to be a live PSP/bank integration.
 *
 * Deterministic test/demo payment tokens:
 * - "pm_tok_reject"  -> simulates immediate authorization rejection (triggers stock release compensation)
 * - "pm_tok_timeout" -> simulates network timeout where Paiement ACTUALLY authorized internally (for reconciliation test)
 * - any other non-PAN token -> immediate authorization success
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.paiement.mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedPaiementStubAdapter implements PaiementPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatedPaiementStubAdapter.class);

    public static final String TOKEN_REJECT = "pm_tok_reject";
    public static final String TOKEN_TIMEOUT_SUCCEEDED_DOWNSTREAM = "pm_tok_timeout";

    private final Map<String, PaymentStatusSnapshot> paymentsByRequestId = new ConcurrentHashMap<>();
    private final Set<String> voidedPaymentIds = ConcurrentHashMap.newKeySet();
    private final Set<String> refundedPaymentIds = ConcurrentHashMap.newKeySet();
    private final AtomicInteger authorizationCallCount = new AtomicInteger(0);

    public SimulatedPaiementStubAdapter() {
        log.warn("[SIMULATED-STUB] PaiementPort running in SIMULATED local stub mode (not a live Paiement microservice)");
    }

    public void reset() {
        paymentsByRequestId.clear();
        voidedPaymentIds.clear();
        refundedPaymentIds.clear();
        authorizationCallCount.set(0);
    }

    public int getAuthorizationCallCount() {
        return authorizationCallCount.get();
    }

    public boolean isPaymentVoided(String paymentId) {
        return paymentId != null && voidedPaymentIds.contains(paymentId);
    }

    public boolean isPaymentRefunded(String paymentId) {
        return paymentId != null && refundedPaymentIds.contains(paymentId);
    }

    @Override
    public PaymentAttemptResult authorizePayment(PaymentAuthorizationCommand command) {
        authorizationCallCount.incrementAndGet();

        PaymentStatusSnapshot existing = paymentsByRequestId.get(command.requestId());
        if (existing != null) {
            return existing.status() == AuthorizationOutcome.AUTHORIZED
                    ? PaymentAttemptResult.authorized(existing.paymentId())
                    : PaymentAttemptResult.rejected(existing.reasonCode());
        }

        if (TOKEN_REJECT.equalsIgnoreCase(command.paymentMethodToken().trim())) {
            paymentsByRequestId.put(
                    command.requestId(),
                    new PaymentStatusSnapshot(command.requestId(), null, AuthorizationOutcome.REJECTED, false, false, false, "CARD_DECLINED")
            );
            return PaymentAttemptResult.rejected("CARD_DECLINED");
        }

        String paymentId = "PAY-SIM-" + UUID.randomUUID().toString().substring(0, 8);
        paymentsByRequestId.put(
                command.requestId(),
                new PaymentStatusSnapshot(command.requestId(), paymentId, AuthorizationOutcome.AUTHORIZED, false, false, false, null)
        );

        if (TOKEN_TIMEOUT_SUCCEEDED_DOWNSTREAM.equalsIgnoreCase(command.paymentMethodToken().trim())) {
            // Simulates real-world timeout: Paiement already committed authorization before the HTTP response dropped!
            log.warn("[SIMULATED-STUB] Simulating payment read timeout after downstream authorized paymentId={}", paymentId);
            return PaymentAttemptResult.pendingOrUnknown("SIMULATED_PAYMENT_READ_TIMEOUT");
        }

        return PaymentAttemptResult.authorized(paymentId);
    }

    @Override
    public CompensationAttemptResult voidAuthorization(String paymentId, OrderId orderId, String requestId, String correlationId) {
        voidedPaymentIds.add(paymentId);
        log.info("[SIMULATED-STUB] Voided payment authorization paymentId={} for orderId={}", paymentId, orderId.value());
        return CompensationAttemptResult.completed();
    }

    @Override
    public CompensationAttemptResult refundPayment(String paymentId, OrderId orderId, Money amount, String requestId, String correlationId) {
        refundedPaymentIds.add(paymentId);
        log.info("[SIMULATED-STUB] Refunded captured payment paymentId={} amount={} for orderId={}",
                paymentId, amount, orderId.value());
        return CompensationAttemptResult.completed();
    }

    @Override
    public Optional<PaymentStatusSnapshot> findPaymentByRequestId(String requestId) {
        return Optional.ofNullable(paymentsByRequestId.get(requestId));
    }
}
