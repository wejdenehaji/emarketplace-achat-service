package com.marketplace.achat.application.usecase;

import com.marketplace.achat.application.exception.ResourceNotFoundException;
import com.marketplace.achat.application.port.in.HandleSagaEventUseCase;
import com.marketplace.achat.application.port.out.InventoryReservationPort;
import com.marketplace.achat.application.port.out.LivraisonFulfilmentPort;
import com.marketplace.achat.application.port.out.MetricsPort;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import com.marketplace.achat.application.port.out.ProcessedEventPort;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.StockReservationState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Idempotent Saga event handler consuming asynchronous outcomes from Inventory, Paiement, and Livraison.
 * Records every processed event ID in PROCESSED_EVENT atomically within the same local DB transaction
 * as the Order state transition and resulting Outbox events.
 */
@Service
public class SagaEventReactionService implements HandleSagaEventUseCase {

    private static final Logger log = LoggerFactory.getLogger(SagaEventReactionService.class);
    public static final String CONSUMER_NAME = "achat-saga-consumer";

    private final OrderRepositoryPort orderRepository;
    private final ProcessedEventPort processedEventPort;
    private final OutboxPort outboxPort;
    private final InventoryReservationPort inventoryReservationPort;
    private final LivraisonFulfilmentPort livraisonFulfilmentPort;
    private final MetricsPort metricsPort;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public SagaEventReactionService(
            OrderRepositoryPort orderRepository,
            ProcessedEventPort processedEventPort,
            OutboxPort outboxPort,
            InventoryReservationPort inventoryReservationPort,
            LivraisonFulfilmentPort livraisonFulfilmentPort,
            MetricsPort metricsPort,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.processedEventPort = processedEventPort;
        this.outboxPort = outboxPort;
        this.inventoryReservationPort = inventoryReservationPort;
        this.livraisonFulfilmentPort = livraisonFulfilmentPort;
        this.metricsPort = metricsPort;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    @Override
    public void handleStockReserved(UUID eventId, OrderId orderId, String reservationId, String correlationId, Instant occurredAt) {
        processIdempotently(eventId, "StockReserved", orderId, order ->
                order.recordStockReserved(reservationId, effectiveTime(occurredAt)));
    }

    @Override
    public void handleStockReservationRejected(UUID eventId, OrderId orderId, String reason, String correlationId, Instant occurredAt) {
        processIdempotently(eventId, "StockReservationRejected", orderId, order ->
                order.recordStockReservationRejected(reason, effectiveTime(occurredAt)));
    }

    @Override
    public void handlePaymentAuthorized(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt) {
        Order updated = processIdempotently(eventId, "PaymentAuthorized", orderId, order -> {
            Instant ts = effectiveTime(occurredAt);
            order.recordPaymentAuthorized(paymentId, ts);
            if (order.status() == OrderStatus.PAYMENT_AUTHORIZED) {
                order.confirm(ts);
            }
        });

        if (updated != null && updated.status() == OrderStatus.CONFIRMED) {
            attemptDeliveryHandoff(updated);
        }
    }

    @Override
    public void handlePaymentRejected(UUID eventId, OrderId orderId, String reason, String correlationId, Instant occurredAt) {
        Order updated = processIdempotently(eventId, "PaymentRejected", orderId, order ->
                order.recordPaymentRejected(reason, effectiveTime(occurredAt)));

        if (updated != null
                && updated.stockReservationState() == StockReservationState.RELEASE_PENDING
                && updated.reservationId() != null) {
            InventoryReservationPort.ReleaseAttemptResult release = inventoryReservationPort.releaseReservation(
                    updated.reservationId(),
                    updated.id(),
                    "rel-ev-" + updated.id().value(),
                    updated.correlationId()
            );
            if (release.outcome() == InventoryReservationPort.ReleaseOutcome.RELEASED) {
                transactionTemplate.executeWithoutResult(status -> {
                    Order reloaded = orderRepository.findById(orderId).orElseThrow();
                    reloaded.recordStockReleased(clock.instant());
                    orderRepository.save(reloaded);
                    outboxPort.enqueueAll(reloaded.pullDomainEvents(), eventId.toString());
                });
            }
        }
    }

    @Override
    public void handlePaymentCaptured(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt) {
        processIdempotently(eventId, "PaymentCaptured", orderId, order ->
                order.recordPaymentCaptured(paymentId, effectiveTime(occurredAt)));
    }

    @Override
    public void handlePaymentVoided(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt) {
        processIdempotently(eventId, "PaymentVoided", orderId, order ->
                order.recordPaymentVoided(effectiveTime(occurredAt)));
    }

    @Override
    public void handleRefundCompleted(UUID eventId, OrderId orderId, String paymentId, String correlationId, Instant occurredAt) {
        processIdempotently(eventId, "RefundCompleted", orderId, order ->
                order.recordRefundCompleted(effectiveTime(occurredAt)));
    }

    @Override
    public void handleFulfilmentAccepted(UUID eventId, OrderId orderId, String fulfilmentRef, String correlationId, Instant occurredAt) {
        processIdempotently(eventId, "FulfilmentAccepted", orderId, order ->
                order.recordDeliveryHandoffAccepted(fulfilmentRef, effectiveTime(occurredAt)));
    }

    @Override
    public void handleFulfilmentStarted(UUID eventId, OrderId orderId, String fulfilmentRef, String correlationId, Instant occurredAt) {
        processIdempotently(eventId, "FulfilmentStarted", orderId, order ->
                order.recordFulfilmentStarted(fulfilmentRef, effectiveTime(occurredAt)));
    }

    private Order processIdempotently(UUID eventId, String eventType, OrderId orderId, Consumer<Order> transition) {
        return transactionTemplate.execute(status -> {
            if (processedEventPort.isProcessed(eventId)) {
                log.info("Skipping duplicate Kafka event eventId={} eventType={} orderId={}",
                        eventId, eventType, orderId.value());
                metricsPort.recordDuplicateEventSkipped(eventType);
                return null;
            }
            Order order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found for event " + eventType + ": " + orderId.value()));

            transition.accept(order);
            Order saved = orderRepository.save(order);
            outboxPort.enqueueAll(order.pullDomainEvents(), eventId.toString());
            processedEventPort.markProcessed(eventId, CONSUMER_NAME, eventType, orderId.value().toString(), clock.instant());
            return saved;
        });
    }

    private void attemptDeliveryHandoff(Order confirmedOrder) {
        LivraisonFulfilmentPort.FulfilmentHandoffResult handoff = livraisonFulfilmentPort.handoffOrder(
                new LivraisonFulfilmentPort.FulfilmentHandoffCommand(
                        confirmedOrder.fulfilmentHandoffRequestId(),
                        confirmedOrder.id(),
                        confirmedOrder.correlationId(),
                        confirmedOrder.buyerSnapshot(),
                        confirmedOrder.deliveryAddressSnapshot(),
                        confirmedOrder.lines()
                )
        );
        if (handoff.outcome() == LivraisonFulfilmentPort.HandoffOutcome.ACCEPTED) {
            transactionTemplate.executeWithoutResult(status -> {
                Order reloaded = orderRepository.findById(confirmedOrder.id()).orElseThrow();
                reloaded.recordDeliveryHandoffAccepted(handoff.fulfilmentRef(), clock.instant());
                orderRepository.save(reloaded);
            });
        }
    }

    private Instant effectiveTime(Instant occurredAt) {
        return occurredAt != null ? occurredAt : clock.instant();
    }
}
