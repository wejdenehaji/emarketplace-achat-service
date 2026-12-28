package com.marketplace.achat.application.usecase;

import com.marketplace.achat.application.dto.OrderView;
import com.marketplace.achat.application.dto.WorkflowReconciliationReport;
import com.marketplace.achat.application.exception.ResourceNotFoundException;
import com.marketplace.achat.application.port.in.ReconcileWorkflowsUseCase;
import com.marketplace.achat.application.port.out.InventoryReservationPort;
import com.marketplace.achat.application.port.out.LivraisonFulfilmentPort;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import com.marketplace.achat.application.port.out.PaiementPort;
import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Reconciliation service for stuck/unknown Saga workflows (FR-19 & timeout recovery).
 * Always queries downstream authoritative state by deterministic request ID before taking action
 * so timed-out reservations or payment authorizations are never blindly retried or double-charged.
 */
@Service
public class WorkflowReconciliationService implements ReconcileWorkflowsUseCase {

    private static final Logger log = LoggerFactory.getLogger(WorkflowReconciliationService.class);

    private final OrderRepositoryPort orderRepository;
    private final OutboxPort outboxPort;
    private final InventoryReservationPort inventoryReservationPort;
    private final PaiementPort paiementPort;
    private final LivraisonFulfilmentPort livraisonFulfilmentPort;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public WorkflowReconciliationService(
            OrderRepositoryPort orderRepository,
            OutboxPort outboxPort,
            InventoryReservationPort inventoryReservationPort,
            PaiementPort paiementPort,
            LivraisonFulfilmentPort livraisonFulfilmentPort,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.outboxPort = outboxPort;
        this.inventoryReservationPort = inventoryReservationPort;
        this.paiementPort = paiementPort;
        this.livraisonFulfilmentPort = livraisonFulfilmentPort;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderView> findStuckWorkflows() {
        return orderRepository.findStuckWorkflowOrders().stream()
                .map(OrderView::from)
                .toList();
    }

    @Override
    public WorkflowReconciliationReport reconcileAllStuck() {
        List<Order> stuckOrders = orderRepository.findStuckWorkflowOrders();
        List<WorkflowReconciliationReport.OrderReconciliationEntry> entries = new ArrayList<>();
        int reconciledCount = 0;

        for (Order stuck : stuckOrders) {
            try {
                WorkflowReconciliationReport.OrderReconciliationEntry entry = reconcileSingleOrder(stuck);
                entries.add(entry);
                if (!entry.actionTaken().startsWith("NO_CHANGE")) {
                    reconciledCount++;
                }
            } catch (RuntimeException ex) {
                log.error("Failed to reconcile orderId={}: {}", stuck.id().value(), ex.getMessage());
                entries.add(new WorkflowReconciliationReport.OrderReconciliationEntry(
                        stuck.id().value(),
                        stuck.status(),
                        stuck.status(),
                        "ERROR: " + ex.getMessage()
                ));
            }
        }
        return new WorkflowReconciliationReport(stuckOrders.size(), reconciledCount, entries);
    }

    @Override
    public WorkflowReconciliationReport.OrderReconciliationEntry reconcileOrder(OrderId orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId.value()));
        return reconcileSingleOrder(order);
    }

    private WorkflowReconciliationReport.OrderReconciliationEntry reconcileSingleOrder(Order order) {
        OrderStatus initialStatus = order.status();
        List<String> actions = new ArrayList<>();

        // 1. Reconcile unknown stock reservation by querying Inventory by deterministic request ID
        if (order.stockReservationState() == StockReservationState.RESERVATION_PENDING) {
            Optional<InventoryReservationPort.ReservationStatusSnapshot> snapshot =
                    inventoryReservationPort.findReservationByRequestId(order.stockReservationRequestId());
            if (snapshot.isPresent()) {
                InventoryReservationPort.ReservationStatusSnapshot s = snapshot.get();
                if (s.status() == InventoryReservationPort.ReservationOutcome.RESERVED) {
                    order = commitUpdate(order.id(), o -> o.recordStockReserved(s.reservationId(), clock.instant()));
                    actions.add("RECONCILED_STOCK_RESERVED");
                } else if (s.status() == InventoryReservationPort.ReservationOutcome.REJECTED) {
                    order = commitUpdate(order.id(), o -> o.recordStockReservationRejected(s.reason(), clock.instant()));
                    actions.add("RECONCILED_STOCK_REJECTED");
                }
            }
        }

        // 2. Reconcile unknown payment authorization by querying Paiement by deterministic request ID (NO duplicate charge!)
        if (order.paymentSettlementState() == PaymentSettlementState.AUTHORIZATION_PENDING) {
            Optional<PaiementPort.PaymentStatusSnapshot> snapshot =
                    paiementPort.findPaymentByRequestId(order.paymentAuthorizationRequestId());
            if (snapshot.isPresent()) {
                PaiementPort.PaymentStatusSnapshot p = snapshot.get();
                if (p.status() == PaiementPort.AuthorizationOutcome.AUTHORIZED) {
                    order = commitUpdate(order.id(), o -> {
                        Instant now = clock.instant();
                        o.recordPaymentAuthorized(p.paymentId(), now);
                        if (p.captured()) {
                            o.recordPaymentCaptured(p.paymentId(), now);
                        }
                        if (o.status() == OrderStatus.PAYMENT_AUTHORIZED) {
                            o.confirm(now);
                        }
                    });
                    actions.add("RECONCILED_PAYMENT_AUTHORIZED_AND_CONFIRMED");
                } else if (p.status() == PaiementPort.AuthorizationOutcome.REJECTED) {
                    order = commitUpdate(order.id(), o -> o.recordPaymentRejected(p.reasonCode(), clock.instant()));
                    actions.add("RECONCILED_PAYMENT_REJECTED");
                }
            }
        }

        // 3. Reconcile pending stock release compensation
        if (order.stockReservationState() == StockReservationState.RELEASE_PENDING && order.reservationId() != null) {
            InventoryReservationPort.ReleaseAttemptResult release = inventoryReservationPort.releaseReservation(
                    order.reservationId(),
                    order.id(),
                    "rel-rec-" + order.id().value(),
                    order.correlationId()
            );
            if (release.outcome() == InventoryReservationPort.ReleaseOutcome.RELEASED) {
                order = commitUpdate(order.id(), o -> o.recordStockReleased(clock.instant()));
                actions.add("RELEASED_STOCK_RESERVATION");
            }
        }

        // 4. Reconcile pending payment void compensation
        if (order.paymentSettlementState() == PaymentSettlementState.VOID_PENDING && order.paymentId() != null) {
            PaiementPort.CompensationAttemptResult voided = paiementPort.voidAuthorization(
                    order.paymentId(),
                    order.id(),
                    order.paymentVoidRequestId(),
                    order.correlationId()
            );
            if (voided.outcome() == PaiementPort.CompensationOutcome.COMPLETED) {
                order = commitUpdate(order.id(), o -> o.recordPaymentVoided(clock.instant()));
                actions.add("VOIDED_PAYMENT_AUTHORIZATION");
            }
        }

        // 5. Reconcile pending payment refund compensation
        if (order.paymentSettlementState() == PaymentSettlementState.REFUND_PENDING && order.paymentId() != null) {
            PaiementPort.CompensationAttemptResult refunded = paiementPort.refundPayment(
                    order.paymentId(),
                    order.id(),
                    order.grandTotal(),
                    order.paymentRefundRequestId(),
                    order.correlationId()
            );
            if (refunded.outcome() == PaiementPort.CompensationOutcome.COMPLETED) {
                order = commitUpdate(order.id(), o -> o.recordRefundCompleted(clock.instant()));
                actions.add("REFUNDED_CAPTURED_PAYMENT");
            }
        }

        // 6. Retry Livraison handoff for CONFIRMED orders whose handoff previously failed
        if (order.status() == OrderStatus.CONFIRMED && order.deliveryHandoffState() == DeliveryHandoffState.HANDOFF_PENDING) {
            LivraisonFulfilmentPort.FulfilmentHandoffResult handoff = livraisonFulfilmentPort.handoffOrder(
                    new LivraisonFulfilmentPort.FulfilmentHandoffCommand(
                            order.fulfilmentHandoffRequestId(),
                            order.id(),
                            order.correlationId(),
                            order.buyerSnapshot(),
                            order.deliveryAddressSnapshot(),
                            order.lines()
                    )
            );
            if (handoff.outcome() == LivraisonFulfilmentPort.HandoffOutcome.ACCEPTED) {
                order = commitUpdate(order.id(), o -> o.recordDeliveryHandoffAccepted(handoff.fulfilmentRef(), clock.instant()));
                actions.add("RETRIED_DELIVERY_HANDOFF_ACCEPTED");
            }
        }

        String summary = actions.isEmpty() ? "NO_CHANGE_STILL_PENDING" : String.join(",", actions);
        return new WorkflowReconciliationReport.OrderReconciliationEntry(
                order.id().value(),
                initialStatus,
                order.status(),
                summary
        );
    }

    private Order commitUpdate(OrderId orderId, java.util.function.Consumer<Order> mutator) {
        return transactionTemplate.execute(status -> {
            Order reloaded = orderRepository.findById(orderId).orElseThrow();
            mutator.accept(reloaded);
            Order saved = orderRepository.save(reloaded);
            outboxPort.enqueueAll(reloaded.pullDomainEvents(), "reconcile-" + orderId.value());
            return saved;
        });
    }
}
