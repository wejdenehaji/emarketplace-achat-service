package com.marketplace.achat.application.usecase;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.CancellationOutcome;
import com.marketplace.achat.application.exception.ResourceNotFoundException;
import com.marketplace.achat.application.port.in.RequestCancellationUseCase;
import com.marketplace.achat.application.port.out.InventoryReservationPort;
import com.marketplace.achat.application.port.out.MetricsPort;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import com.marketplace.achat.application.port.out.PaiementPort;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;

/**
 * Cancellation Saga Orchestrator.
 * Enforces the ProcessingStarted cancellation boundary, coordinates Inventory reservation release
 * and Paiement void/refund compensation, and emits OrderCancelled only after all required
 * compensations succeed.
 */
@Service
public class CancellationSagaOrchestrator implements RequestCancellationUseCase {

    private static final Logger log = LoggerFactory.getLogger(CancellationSagaOrchestrator.class);

    private final OrderRepositoryPort orderRepository;
    private final OutboxPort outboxPort;
    private final InventoryReservationPort inventoryReservationPort;
    private final PaiementPort paiementPort;
    private final MetricsPort metricsPort;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public CancellationSagaOrchestrator(
            OrderRepositoryPort orderRepository,
            OutboxPort outboxPort,
            InventoryReservationPort inventoryReservationPort,
            PaiementPort paiementPort,
            MetricsPort metricsPort,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.outboxPort = outboxPort;
        this.inventoryReservationPort = inventoryReservationPort;
        this.paiementPort = paiementPort;
        this.metricsPort = metricsPort;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    @Override
    public CancellationOutcome requestCancellation(
            OrderId orderId,
            String reason,
            String idempotencyKey,
            AuthenticatedBuyer actor
    ) {
        record StepOneResult(Order order, boolean accepted) {}

        StepOneResult stepOne = transactionTemplate.execute(status -> {
            Order order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId.value()));
            OrderQueryService.assertCanAccessOrder(order, actor, clock);

            Instant now = clock.instant();
            boolean accepted = order.requestCancellation(reason, now);
            Order saved = orderRepository.save(order);
            outboxPort.enqueueAll(order.pullDomainEvents(), idempotencyKey);
            return new StepOneResult(saved, accepted);
        });

        if (!stepOne.accepted()) {
            metricsPort.recordCancellationOutcome("rejected");
            return new CancellationOutcome(
                    orderId.value(),
                    stepOne.order().status(),
                    CancellationOutcome.ResultType.REJECTED_PAST_BOUNDARY,
                    "Cancellation rejected because fulfilment processing has already started (status="
                            + stepOne.order().status() + "). Use the separate returns/refunds workflow."
            );
        }

        Order current = stepOne.order();
        if (current.status() == OrderStatus.CANCELLED) {
            metricsPort.recordCancellationOutcome("cancelled");
            return new CancellationOutcome(
                    current.id().value(),
                    current.status(),
                    CancellationOutcome.ResultType.CANCELLED,
                    "Order cancelled"
            );
        }

        // Execute Inventory release compensation if required
        if (current.stockReservationState() == StockReservationState.RELEASE_PENDING && current.reservationId() != null) {
            InventoryReservationPort.ReleaseAttemptResult releaseResult = inventoryReservationPort.releaseReservation(
                    current.reservationId(),
                    current.id(),
                    "rel-cancel-" + current.id().value(),
                    current.correlationId()
            );
            if (releaseResult.outcome() == InventoryReservationPort.ReleaseOutcome.RELEASED) {
                current = transactionTemplate.execute(status -> {
                    Order reloaded = orderRepository.findById(orderId).orElseThrow();
                    reloaded.recordStockReleased(clock.instant());
                    Order saved = orderRepository.save(reloaded);
                    outboxPort.enqueueAll(reloaded.pullDomainEvents(), idempotencyKey);
                    return saved;
                });
            } else {
                log.warn("Inventory release pending reconciliation during cancellation of orderId={}", orderId.value());
            }
        }

        // Execute Paiement void or refund compensation depending on payment settlement state
        if (current.paymentSettlementState() == PaymentSettlementState.VOID_PENDING && current.paymentId() != null) {
            PaiementPort.CompensationAttemptResult voidResult = paiementPort.voidAuthorization(
                    current.paymentId(),
                    current.id(),
                    current.paymentVoidRequestId(),
                    current.correlationId()
            );
            if (voidResult.outcome() == PaiementPort.CompensationOutcome.COMPLETED) {
                current = transactionTemplate.execute(status -> {
                    Order reloaded = orderRepository.findById(orderId).orElseThrow();
                    reloaded.recordPaymentVoided(clock.instant());
                    Order saved = orderRepository.save(reloaded);
                    outboxPort.enqueueAll(reloaded.pullDomainEvents(), idempotencyKey);
                    return saved;
                });
            } else {
                log.warn("Payment void pending reconciliation during cancellation of orderId={}", orderId.value());
            }
        } else if (current.paymentSettlementState() == PaymentSettlementState.REFUND_PENDING && current.paymentId() != null) {
            PaiementPort.CompensationAttemptResult refundResult = paiementPort.refundPayment(
                    current.paymentId(),
                    current.id(),
                    current.grandTotal(),
                    current.paymentRefundRequestId(),
                    current.correlationId()
            );
            if (refundResult.outcome() == PaiementPort.CompensationOutcome.COMPLETED) {
                current = transactionTemplate.execute(status -> {
                    Order reloaded = orderRepository.findById(orderId).orElseThrow();
                    reloaded.recordRefundCompleted(clock.instant());
                    Order saved = orderRepository.save(reloaded);
                    outboxPort.enqueueAll(reloaded.pullDomainEvents(), idempotencyKey);
                    return saved;
                });
            } else {
                log.warn("Payment refund pending reconciliation during cancellation of orderId={}", orderId.value());
            }
        }

        if (current.status() == OrderStatus.CANCELLED) {
            metricsPort.recordCancellationOutcome("cancelled");
            return new CancellationOutcome(
                    current.id().value(),
                    current.status(),
                    CancellationOutcome.ResultType.CANCELLED,
                    "Order cancelled and all compensations completed"
            );
        }

        metricsPort.recordCancellationOutcome("pending");
        return new CancellationOutcome(
                current.id().value(),
                current.status(),
                CancellationOutcome.ResultType.CANCELLATION_PENDING,
                "Order cancellation accepted and awaiting asynchronous compensation confirmation"
        );
    }
}
