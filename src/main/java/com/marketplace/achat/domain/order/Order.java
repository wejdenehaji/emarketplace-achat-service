package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.order.event.OrderCancellationRejectedEvent;
import com.marketplace.achat.domain.order.event.OrderCancellationRequestedEvent;
import com.marketplace.achat.domain.order.event.OrderCancelledEvent;
import com.marketplace.achat.domain.order.event.OrderConfirmedEvent;
import com.marketplace.achat.domain.order.event.OrderReadyForFulfilmentEvent;
import com.marketplace.achat.domain.order.event.OrderSubmittedEvent;
import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.DomainEvent;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.IllegalStateTransitionException;
import com.marketplace.achat.domain.shared.Money;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Order Aggregate Root.
 * Owns the customer purchase record, immutable commercial snapshots, order lifecycle state machine,
 * cancellation boundary enforcement, and Saga coordination references.
 */
public final class Order {

    private final OrderId id;
    private final CartId cartId;
    private final CustomerId customerId;
    private final GuestAccessGrant guestAccessGrant;
    private final String idempotencyKey;
    private final String correlationId;

    private final BuyerSnapshot buyerSnapshot;
    private final AddressSnapshot deliveryAddressSnapshot;
    private final String priceQuoteId;
    private final String taxCalculationRef;
    private final List<OrderLine> lines;

    private final Currency currency;
    private final Money subtotal;
    private final Money discountTotal;
    private final Money taxTotal;
    private final Money deliveryCharge;
    private final Money grandTotal;

    private OrderStatus status;
    private StockReservationState stockReservationState;
    private PaymentSettlementState paymentSettlementState;
    private DeliveryHandoffState deliveryHandoffState;

    private String reservationId;
    private String paymentId;
    private String fulfilmentRef;
    private String failureReason;
    private String cancellationReason;

    private final Instant createdAt;
    private Instant updatedAt;
    private Instant confirmedAt;
    private Instant processingStartedAt;
    private Instant cancelledAt;
    private final long version;

    private final List<DomainEvent> pendingEvents = new ArrayList<>();

    private Order(
            OrderId id,
            CartId cartId,
            CustomerId customerId,
            GuestAccessGrant guestAccessGrant,
            String idempotencyKey,
            String correlationId,
            BuyerSnapshot buyerSnapshot,
            AddressSnapshot deliveryAddressSnapshot,
            String priceQuoteId,
            String taxCalculationRef,
            List<OrderLine> lines,
            Money subtotal,
            Money discountTotal,
            Money taxTotal,
            Money deliveryCharge,
            Money grandTotal,
            OrderStatus status,
            StockReservationState stockReservationState,
            PaymentSettlementState paymentSettlementState,
            DeliveryHandoffState deliveryHandoffState,
            String reservationId,
            String paymentId,
            String fulfilmentRef,
            String failureReason,
            String cancellationReason,
            Instant createdAt,
            Instant updatedAt,
            Instant confirmedAt,
            Instant processingStartedAt,
            Instant cancelledAt,
            long version
    ) {
        if (id == null) throw new DomainRuleViolationException("OrderId must not be null");
        if (cartId == null) throw new DomainRuleViolationException("CartId must not be null");
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new DomainRuleViolationException("Order idempotencyKey must not be blank");
        }
        if (correlationId == null || correlationId.isBlank()) {
            throw new DomainRuleViolationException("Order correlationId must not be blank");
        }
        if (buyerSnapshot == null) throw new DomainRuleViolationException("BuyerSnapshot must not be null");
        if (deliveryAddressSnapshot == null) throw new DomainRuleViolationException("AddressSnapshot must not be null");
        if (priceQuoteId == null || priceQuoteId.isBlank()) {
            throw new DomainRuleViolationException("priceQuoteId must not be blank");
        }
        if (taxCalculationRef == null || taxCalculationRef.isBlank()) {
            throw new DomainRuleViolationException("taxCalculationRef must not be blank");
        }
        if (lines == null || lines.isEmpty()) {
            throw new DomainRuleViolationException("EMPTY_ORDER", "An order must contain at least one order line");
        }
        if (customerId == null && guestAccessGrant == null) {
            throw new DomainRuleViolationException("Guest order must have an expiring GuestAccessGrant");
        }
        if (customerId != null && guestAccessGrant != null) {
            throw new DomainRuleViolationException("Registered customer order must not carry a GuestAccessGrant");
        }
        if (status == null || stockReservationState == null || paymentSettlementState == null || deliveryHandoffState == null) {
            throw new DomainRuleViolationException("Order lifecycle and coordination states must not be null");
        }
        if (createdAt == null || updatedAt == null) {
            throw new DomainRuleViolationException("Order createdAt and updatedAt must not be null");
        }

        List<OrderLine> immutableLines = List.copyOf(lines);
        Currency lineCurrency = immutableLines.getFirst().unitPrice().currency();

        Money computedSubtotal = Money.zero(lineCurrency);
        Money computedDiscount = Money.zero(lineCurrency);
        Money computedTax = Money.zero(lineCurrency);
        for (OrderLine line : immutableLines) {
            if (!line.unitPrice().currency().equals(lineCurrency)) {
                throw new DomainRuleViolationException("All order lines must share currency " + lineCurrency.getCurrencyCode());
            }
            computedSubtotal = computedSubtotal.add(line.grossSubtotal());
            computedDiscount = computedDiscount.add(line.discountAmount());
            computedTax = computedTax.add(line.taxAmount());
        }

        if (subtotal == null || discountTotal == null || taxTotal == null || deliveryCharge == null || grandTotal == null) {
            throw new DomainRuleViolationException("Order totals must not be null");
        }
        deliveryCharge.requireNonNegative("deliveryCharge");
        if (!computedSubtotal.equals(subtotal)) {
            throw new DomainRuleViolationException("Order subtotal mismatch: expected " + computedSubtotal + " got " + subtotal);
        }
        if (!computedDiscount.equals(discountTotal)) {
            throw new DomainRuleViolationException("Order discountTotal mismatch: expected " + computedDiscount + " got " + discountTotal);
        }
        if (discountTotal.isGreaterThan(subtotal)) {
            throw new DomainRuleViolationException("Order discountTotal cannot exceed subtotal");
        }
        if (!computedTax.equals(taxTotal)) {
            throw new DomainRuleViolationException("Order taxTotal mismatch: expected " + computedTax + " got " + taxTotal);
        }
        Money expectedGrandTotal = subtotal.subtract(discountTotal).add(taxTotal).add(deliveryCharge);
        if (!expectedGrandTotal.equals(grandTotal)) {
            throw new DomainRuleViolationException(
                    "Order grandTotal invariant violated: expected " + expectedGrandTotal + " got " + grandTotal
            );
        }
        grandTotal.requireNonNegative("grandTotal");

        this.id = id;
        this.cartId = cartId;
        this.customerId = customerId;
        this.guestAccessGrant = guestAccessGrant;
        this.idempotencyKey = idempotencyKey.trim();
        this.correlationId = correlationId.trim();
        this.buyerSnapshot = buyerSnapshot;
        this.deliveryAddressSnapshot = deliveryAddressSnapshot;
        this.priceQuoteId = priceQuoteId.trim();
        this.taxCalculationRef = taxCalculationRef.trim();
        this.lines = immutableLines;
        this.currency = lineCurrency;
        this.subtotal = subtotal;
        this.discountTotal = discountTotal;
        this.taxTotal = taxTotal;
        this.deliveryCharge = deliveryCharge;
        this.grandTotal = grandTotal;
        this.status = status;
        this.stockReservationState = stockReservationState;
        this.paymentSettlementState = paymentSettlementState;
        this.deliveryHandoffState = deliveryHandoffState;
        this.reservationId = reservationId;
        this.paymentId = paymentId;
        this.fulfilmentRef = fulfilmentRef;
        this.failureReason = failureReason;
        this.cancellationReason = cancellationReason;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.confirmedAt = confirmedAt;
        this.processingStartedAt = processingStartedAt;
        this.cancelledAt = cancelledAt;
        this.version = version;
    }

    public static Order createPending(
            CartId cartId,
            CustomerId customerId,
            GuestAccessGrant guestAccessGrant,
            String idempotencyKey,
            String correlationId,
            BuyerSnapshot buyerSnapshot,
            AddressSnapshot deliveryAddressSnapshot,
            String priceQuoteId,
            String taxCalculationRef,
            List<OrderLine> lines,
            Money deliveryCharge,
            Instant now
    ) {
        if (lines == null || lines.isEmpty()) {
            throw new DomainRuleViolationException("EMPTY_ORDER", "An order must contain at least one order line");
        }
        Currency currency = lines.getFirst().unitPrice().currency();
        Money effectiveDelivery = deliveryCharge != null ? deliveryCharge : Money.zero(currency);

        Money subtotal = Money.zero(currency);
        Money discountTotal = Money.zero(currency);
        Money taxTotal = Money.zero(currency);
        for (OrderLine line : lines) {
            subtotal = subtotal.add(line.grossSubtotal());
            discountTotal = discountTotal.add(line.discountAmount());
            taxTotal = taxTotal.add(line.taxAmount());
        }
        Money grandTotal = subtotal.subtract(discountTotal).add(taxTotal).add(effectiveDelivery);

        Order order = new Order(
                OrderId.newId(),
                cartId,
                customerId,
                guestAccessGrant,
                idempotencyKey,
                correlationId,
                buyerSnapshot,
                deliveryAddressSnapshot,
                priceQuoteId,
                taxCalculationRef,
                lines,
                subtotal,
                discountTotal,
                taxTotal,
                effectiveDelivery,
                grandTotal,
                OrderStatus.PENDING,
                StockReservationState.NONE,
                PaymentSettlementState.NONE,
                DeliveryHandoffState.NOT_READY,
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                null,
                null,
                null,
                0L
        );

        order.pendingEvents.add(new OrderSubmittedEvent(
                UUID.randomUUID(),
                order.id.value(),
                order.correlationId,
                customerId != null ? customerId.value() : null,
                order.grandTotal.amount(),
                order.currency.getCurrencyCode(),
                order.lines.size(),
                now
        ));
        return order;
    }

    public static Order reconstitute(
            OrderId id,
            CartId cartId,
            CustomerId customerId,
            GuestAccessGrant guestAccessGrant,
            String idempotencyKey,
            String correlationId,
            BuyerSnapshot buyerSnapshot,
            AddressSnapshot deliveryAddressSnapshot,
            String priceQuoteId,
            String taxCalculationRef,
            List<OrderLine> lines,
            Money subtotal,
            Money discountTotal,
            Money taxTotal,
            Money deliveryCharge,
            Money grandTotal,
            OrderStatus status,
            StockReservationState stockReservationState,
            PaymentSettlementState paymentSettlementState,
            DeliveryHandoffState deliveryHandoffState,
            String reservationId,
            String paymentId,
            String fulfilmentRef,
            String failureReason,
            String cancellationReason,
            Instant createdAt,
            Instant updatedAt,
            Instant confirmedAt,
            Instant processingStartedAt,
            Instant cancelledAt,
            long version
    ) {
        return new Order(
                id, cartId, customerId, guestAccessGrant, idempotencyKey, correlationId,
                buyerSnapshot, deliveryAddressSnapshot, priceQuoteId, taxCalculationRef,
                lines, subtotal, discountTotal, taxTotal, deliveryCharge, grandTotal,
                status, stockReservationState, paymentSettlementState, deliveryHandoffState,
                reservationId, paymentId, fulfilmentRef, failureReason, cancellationReason,
                createdAt, updatedAt, confirmedAt, processingStartedAt, cancelledAt, version
        );
    }

    // ---- Deterministic outbound integration request IDs ----

    public String stockReservationRequestId() {
        return "res-" + id.value();
    }

    public String paymentAuthorizationRequestId() {
        return "pay-auth-" + id.value();
    }

    public String paymentVoidRequestId() {
        return "pay-void-" + id.value();
    }

    public String paymentRefundRequestId() {
        return "pay-refund-" + id.value();
    }

    public String fulfilmentHandoffRequestId() {
        return "ship-" + id.value();
    }

    // ---- Checkout Saga state transitions ----

    public void markStockReservationPending(Instant now) {
        if (status == OrderStatus.PENDING && stockReservationState == StockReservationState.RESERVATION_PENDING) {
            return;
        }
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateTransitionException("Cannot mark stock reservation pending in status " + status);
        }
        this.stockReservationState = StockReservationState.RESERVATION_PENDING;
        this.updatedAt = now;
    }

    public void recordStockReserved(String externalReservationId, Instant now) {
        if (externalReservationId == null || externalReservationId.isBlank()) {
            throw new DomainRuleViolationException("External reservationId must not be blank");
        }
        String cleanId = externalReservationId.trim();
        if (Objects.equals(this.reservationId, cleanId)
                && (status == OrderStatus.STOCK_RESERVED
                || status == OrderStatus.PAYMENT_AUTHORIZED
                || status == OrderStatus.CONFIRMED
                || status == OrderStatus.PROCESSING)) {
            return; // Idempotent duplicate event guard
        }
        if (status == OrderStatus.CANCELLATION_PENDING) {
            // Late reservation arrived while buyer already requested cancellation -> mark for release
            this.reservationId = cleanId;
            this.stockReservationState = StockReservationState.RELEASE_PENDING;
            this.updatedAt = now;
            return;
        }
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateTransitionException("Cannot record StockReserved when order status is " + status);
        }
        this.reservationId = cleanId;
        this.stockReservationState = StockReservationState.RESERVED;
        this.status = OrderStatus.STOCK_RESERVED;
        this.updatedAt = now;
    }

    public void recordStockReservationRejected(String reason, Instant now) {
        if (status == OrderStatus.REJECTED && stockReservationState == StockReservationState.REJECTED) {
            return;
        }
        if (status == OrderStatus.CANCELLATION_PENDING) {
            this.stockReservationState = StockReservationState.REJECTED;
            this.updatedAt = now;
            tryCompleteCancellation(now);
            return;
        }
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateTransitionException("Cannot record StockReservationRejected when order status is " + status);
        }
        this.stockReservationState = StockReservationState.REJECTED;
        this.status = OrderStatus.REJECTED;
        this.failureReason = nonBlankOrDefault(reason, "Stock reservation rejected by Inventory");
        this.updatedAt = now;
    }

    public void markPaymentAuthorizationPending(Instant now) {
        if (status == OrderStatus.STOCK_RESERVED && paymentSettlementState == PaymentSettlementState.AUTHORIZATION_PENDING) {
            return;
        }
        if (status != OrderStatus.STOCK_RESERVED) {
            throw new IllegalStateTransitionException("Cannot mark payment authorization pending in status " + status);
        }
        this.paymentSettlementState = PaymentSettlementState.AUTHORIZATION_PENDING;
        this.updatedAt = now;
    }

    public void recordPaymentAuthorized(String externalPaymentId, Instant now) {
        if (externalPaymentId == null || externalPaymentId.isBlank()) {
            throw new DomainRuleViolationException("External paymentId must not be blank");
        }
        String cleanId = externalPaymentId.trim();
        if (Objects.equals(this.paymentId, cleanId)
                && (status == OrderStatus.PAYMENT_AUTHORIZED
                || status == OrderStatus.CONFIRMED
                || status == OrderStatus.PROCESSING
                || status == OrderStatus.SHIPPED
                || status == OrderStatus.DELIVERED)) {
            return; // Idempotent guard
        }
        if (status == OrderStatus.CANCELLATION_PENDING) {
            // Late authorization arrived while cancellation was pending -> must void it
            this.paymentId = cleanId;
            this.paymentSettlementState = PaymentSettlementState.VOID_PENDING;
            this.updatedAt = now;
            return;
        }
        if (status != OrderStatus.STOCK_RESERVED || stockReservationState != StockReservationState.RESERVED) {
            throw new IllegalStateTransitionException(
                    "Cannot record PaymentAuthorized unless stock is RESERVED (status=" + status + ", stock=" + stockReservationState + ")"
            );
        }
        this.paymentId = cleanId;
        this.paymentSettlementState = PaymentSettlementState.AUTHORIZED;
        this.status = OrderStatus.PAYMENT_AUTHORIZED;
        this.updatedAt = now;
    }

    public void recordPaymentRejected(String reason, Instant now) {
        if (status == OrderStatus.REJECTED && paymentSettlementState == PaymentSettlementState.REJECTED) {
            return;
        }
        if (status == OrderStatus.CANCELLATION_PENDING) {
            this.paymentSettlementState = PaymentSettlementState.REJECTED;
            this.updatedAt = now;
            tryCompleteCancellation(now);
            return;
        }
        if (status != OrderStatus.STOCK_RESERVED) {
            throw new IllegalStateTransitionException("Cannot record PaymentRejected when order status is " + status);
        }
        this.paymentSettlementState = PaymentSettlementState.REJECTED;
        this.failureReason = nonBlankOrDefault(reason, "Payment authorization rejected by Paiement");
        if (this.stockReservationState == StockReservationState.RESERVED
                || this.stockReservationState == StockReservationState.RESERVATION_PENDING) {
            this.stockReservationState = StockReservationState.RELEASE_PENDING;
        } else {
            this.status = OrderStatus.REJECTED;
        }
        this.updatedAt = now;
    }

    public void confirm(Instant now) {
        if (status == OrderStatus.CONFIRMED) {
            return;
        }
        if (status != OrderStatus.PAYMENT_AUTHORIZED) {
            throw new IllegalStateTransitionException(
                    "Order cannot be confirmed from status " + status + "; stock reservation and payment authorization must succeed first"
            );
        }
        if (stockReservationState != StockReservationState.RESERVED || reservationId == null) {
            throw new IllegalStateTransitionException("Order cannot be confirmed without a confirmed Inventory reservation");
        }
        if ((paymentSettlementState != PaymentSettlementState.AUTHORIZED && paymentSettlementState != PaymentSettlementState.CAPTURED)
                || paymentId == null) {
            throw new IllegalStateTransitionException("Order cannot be confirmed without an authorized payment");
        }
        this.status = OrderStatus.CONFIRMED;
        this.deliveryHandoffState = DeliveryHandoffState.HANDOFF_PENDING;
        this.confirmedAt = now;
        this.updatedAt = now;

        this.pendingEvents.add(new OrderConfirmedEvent(
                UUID.randomUUID(),
                this.id.value(),
                this.correlationId,
                this.customerId != null ? this.customerId.value() : null,
                this.reservationId,
                this.paymentId,
                this.subtotal.amount(),
                this.discountTotal.amount(),
                this.taxTotal.amount(),
                this.deliveryCharge.amount(),
                this.grandTotal.amount(),
                this.currency.getCurrencyCode(),
                now
        ));
        this.pendingEvents.add(new OrderReadyForFulfilmentEvent(
                UUID.randomUUID(),
                this.id.value(),
                this.correlationId,
                this.deliveryAddressSnapshot.formattedSummary(),
                this.lines.size(),
                now
        ));
    }

    public void recordPaymentCaptured(String externalPaymentId, Instant now) {
        if (paymentSettlementState == PaymentSettlementState.CAPTURED) {
            return;
        }
        if (status == OrderStatus.REJECTED || status == OrderStatus.CANCELLED) {
            throw new IllegalStateTransitionException("Cannot record PaymentCaptured in terminal status " + status);
        }
        if (this.paymentId == null && externalPaymentId != null && !externalPaymentId.isBlank()) {
            this.paymentId = externalPaymentId.trim();
        }
        if (status == OrderStatus.CANCELLATION_PENDING) {
            this.paymentSettlementState = PaymentSettlementState.REFUND_PENDING;
        } else {
            this.paymentSettlementState = PaymentSettlementState.CAPTURED;
        }
        this.updatedAt = now;
    }

    public void recordDeliveryHandoffAccepted(String externalFulfilmentRef, Instant now) {
        if (externalFulfilmentRef == null || externalFulfilmentRef.isBlank()) {
            throw new DomainRuleViolationException("Fulfilment reference must not be blank");
        }
        if (deliveryHandoffState == DeliveryHandoffState.ACCEPTED || deliveryHandoffState == DeliveryHandoffState.FULFILMENT_STARTED) {
            return;
        }
        if (status != OrderStatus.CONFIRMED) {
            throw new IllegalStateTransitionException("Cannot accept delivery handoff when order status is " + status);
        }
        this.fulfilmentRef = externalFulfilmentRef.trim();
        this.deliveryHandoffState = DeliveryHandoffState.ACCEPTED;
        this.updatedAt = now;
    }

    public void recordFulfilmentStarted(String externalFulfilmentRef, Instant now) {
        if (status == OrderStatus.PROCESSING || status == OrderStatus.SHIPPED || status == OrderStatus.DELIVERED) {
            return; // Idempotent guard
        }
        if (status != OrderStatus.CONFIRMED) {
            throw new IllegalStateTransitionException(
                    "Cannot transition to PROCESSING (FulfilmentStarted) from status " + status
            );
        }
        if (externalFulfilmentRef != null && !externalFulfilmentRef.isBlank()) {
            this.fulfilmentRef = externalFulfilmentRef.trim();
        }
        this.status = OrderStatus.PROCESSING;
        this.deliveryHandoffState = DeliveryHandoffState.FULFILMENT_STARTED;
        this.processingStartedAt = now;
        this.updatedAt = now;
    }

    public void recordShipped(Instant now) {
        if (status == OrderStatus.SHIPPED || status == OrderStatus.DELIVERED) {
            return;
        }
        if (status != OrderStatus.PROCESSING) {
            throw new IllegalStateTransitionException("Cannot transition to SHIPPED from status " + status);
        }
        this.status = OrderStatus.SHIPPED;
        this.updatedAt = now;
    }

    public void recordDelivered(Instant now) {
        if (status == OrderStatus.DELIVERED) {
            return;
        }
        if (status != OrderStatus.SHIPPED) {
            throw new IllegalStateTransitionException("Cannot transition to DELIVERED from status " + status);
        }
        this.status = OrderStatus.DELIVERED;
        this.updatedAt = now;
    }

    // ---- Cancellation & Compensation ----

    public boolean isPastCancellationBoundary() {
        return status == OrderStatus.PROCESSING
                || status == OrderStatus.SHIPPED
                || status == OrderStatus.DELIVERED
                || deliveryHandoffState == DeliveryHandoffState.FULFILMENT_STARTED;
    }

    /**
     * Initiates order cancellation.
     *
     * @return {@code true} if cancellation was accepted (order is now CANCELLATION_PENDING or CANCELLED);
     *         {@code false} if rejected because fulfilment processing has already started (status unchanged,
     *         {@link OrderCancellationRejectedEvent} emitted).
     */
    public boolean requestCancellation(String reason, Instant now) {
        String effectiveReason = nonBlankOrDefault(reason, "Buyer requested cancellation");
        if (status == OrderStatus.CANCELLED || status == OrderStatus.CANCELLATION_PENDING) {
            return true; // Idempotent
        }
        if (status == OrderStatus.REJECTED) {
            throw new IllegalStateTransitionException("Cannot cancel an order that is already REJECTED");
        }
        if (isPastCancellationBoundary()) {
            this.updatedAt = now;
            this.pendingEvents.add(new OrderCancellationRejectedEvent(
                    UUID.randomUUID(),
                    this.id.value(),
                    this.correlationId,
                    this.status.name(),
                    "Cancellation blocked: fulfilment processing has already started (status=" + this.status + ")",
                    now
            ));
            return false;
        }

        boolean stockReleaseNeeded = (stockReservationState == StockReservationState.RESERVED
                || stockReservationState == StockReservationState.RESERVATION_PENDING);
        boolean paymentVoidNeeded = (paymentSettlementState == PaymentSettlementState.AUTHORIZED
                || paymentSettlementState == PaymentSettlementState.AUTHORIZATION_PENDING);
        boolean paymentRefundNeeded = (paymentSettlementState == PaymentSettlementState.CAPTURED);

        this.status = OrderStatus.CANCELLATION_PENDING;
        this.cancellationReason = effectiveReason;
        if (stockReleaseNeeded) {
            this.stockReservationState = StockReservationState.RELEASE_PENDING;
        }
        if (paymentVoidNeeded) {
            this.paymentSettlementState = PaymentSettlementState.VOID_PENDING;
        } else if (paymentRefundNeeded) {
            this.paymentSettlementState = PaymentSettlementState.REFUND_PENDING;
        }
        this.updatedAt = now;

        this.pendingEvents.add(new OrderCancellationRequestedEvent(
                UUID.randomUUID(),
                this.id.value(),
                this.correlationId,
                effectiveReason,
                this.reservationId,
                this.paymentId,
                stockReleaseNeeded,
                paymentVoidNeeded,
                paymentRefundNeeded,
                now
        ));

        tryCompleteCancellation(now);
        return true;
    }

    public void recordStockReleased(Instant now) {
        if (stockReservationState == StockReservationState.RELEASED) {
            return;
        }
        if (stockReservationState != StockReservationState.RELEASE_PENDING
                && stockReservationState != StockReservationState.RESERVED) {
            throw new IllegalStateTransitionException("Cannot record stock released from state " + stockReservationState);
        }
        this.stockReservationState = StockReservationState.RELEASED;
        this.updatedAt = now;

        if (status == OrderStatus.STOCK_RESERVED && paymentSettlementState == PaymentSettlementState.REJECTED) {
            this.status = OrderStatus.REJECTED;
        } else if (status == OrderStatus.CANCELLATION_PENDING) {
            tryCompleteCancellation(now);
        }
    }

    public void recordPaymentVoided(Instant now) {
        if (paymentSettlementState == PaymentSettlementState.VOIDED) {
            return;
        }
        if (paymentSettlementState != PaymentSettlementState.VOID_PENDING
                && paymentSettlementState != PaymentSettlementState.AUTHORIZED) {
            throw new IllegalStateTransitionException("Cannot record PaymentVoided from state " + paymentSettlementState);
        }
        this.paymentSettlementState = PaymentSettlementState.VOIDED;
        this.updatedAt = now;
        if (status == OrderStatus.CANCELLATION_PENDING) {
            tryCompleteCancellation(now);
        }
    }

    public void recordRefundCompleted(Instant now) {
        if (paymentSettlementState == PaymentSettlementState.REFUNDED) {
            return;
        }
        if (paymentSettlementState != PaymentSettlementState.REFUND_PENDING
                && paymentSettlementState != PaymentSettlementState.CAPTURED) {
            throw new IllegalStateTransitionException("Cannot record RefundCompleted from state " + paymentSettlementState);
        }
        this.paymentSettlementState = PaymentSettlementState.REFUNDED;
        this.updatedAt = now;
        if (status == OrderStatus.CANCELLATION_PENDING) {
            tryCompleteCancellation(now);
        }
    }

    private void tryCompleteCancellation(Instant now) {
        if (status != OrderStatus.CANCELLATION_PENDING) {
            return;
        }
        boolean stockCompensated = stockReservationState == StockReservationState.NONE
                || stockReservationState == StockReservationState.REJECTED
                || stockReservationState == StockReservationState.RELEASED;
        boolean paymentCompensated = paymentSettlementState == PaymentSettlementState.NONE
                || paymentSettlementState == PaymentSettlementState.REJECTED
                || paymentSettlementState == PaymentSettlementState.VOIDED
                || paymentSettlementState == PaymentSettlementState.REFUNDED;

        if (stockCompensated && paymentCompensated) {
            this.status = OrderStatus.CANCELLED;
            this.cancelledAt = now;
            this.updatedAt = now;
            this.pendingEvents.add(new OrderCancelledEvent(
                    UUID.randomUUID(),
                    this.id.value(),
                    this.correlationId,
                    this.cancellationReason,
                    this.reservationId,
                    this.paymentId,
                    now
            ));
        }
    }

    public boolean needsReconciliation() {
        return stockReservationState == StockReservationState.RESERVATION_PENDING
                || stockReservationState == StockReservationState.RELEASE_PENDING
                || paymentSettlementState == PaymentSettlementState.AUTHORIZATION_PENDING
                || paymentSettlementState == PaymentSettlementState.VOID_PENDING
                || paymentSettlementState == PaymentSettlementState.REFUND_PENDING
                || (status == OrderStatus.CONFIRMED && deliveryHandoffState == DeliveryHandoffState.HANDOFF_PENDING);
    }

    public boolean isAccessibleByRegisteredCustomer(CustomerId authenticatedCustomerId) {
        return this.customerId != null && this.customerId.equals(authenticatedCustomerId);
    }

    public boolean isAccessibleByGuestTokenHash(String tokenHash, Instant now) {
        return this.customerId == null
                && this.guestAccessGrant != null
                && this.guestAccessGrant.matchesHashAndValidAt(tokenHash, now);
    }

    public List<DomainEvent> pullDomainEvents() {
        List<DomainEvent> snapshot = List.copyOf(pendingEvents);
        pendingEvents.clear();
        return snapshot;
    }

    private static String nonBlankOrDefault(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }

    // ---- Getters ----

    public OrderId id() { return id; }
    public CartId cartId() { return cartId; }
    public CustomerId customerId() { return customerId; }
    public GuestAccessGrant guestAccessGrant() { return guestAccessGrant; }
    public boolean isGuestOrder() { return customerId == null; }
    public String idempotencyKey() { return idempotencyKey; }
    public String correlationId() { return correlationId; }
    public BuyerSnapshot buyerSnapshot() { return buyerSnapshot; }
    public AddressSnapshot deliveryAddressSnapshot() { return deliveryAddressSnapshot; }
    public String priceQuoteId() { return priceQuoteId; }
    public String taxCalculationRef() { return taxCalculationRef; }
    public List<OrderLine> lines() { return lines; }
    public Currency currency() { return currency; }
    public Money subtotal() { return subtotal; }
    public Money discountTotal() { return discountTotal; }
    public Money taxTotal() { return taxTotal; }
    public Money deliveryCharge() { return deliveryCharge; }
    public Money grandTotal() { return grandTotal; }
    public OrderStatus status() { return status; }
    public StockReservationState stockReservationState() { return stockReservationState; }
    public PaymentSettlementState paymentSettlementState() { return paymentSettlementState; }
    public DeliveryHandoffState deliveryHandoffState() { return deliveryHandoffState; }
    public String reservationId() { return reservationId; }
    public String paymentId() { return paymentId; }
    public String fulfilmentRef() { return fulfilmentRef; }
    public String failureReason() { return failureReason; }
    public String cancellationReason() { return cancellationReason; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }
    public Instant confirmedAt() { return confirmedAt; }
    public Instant processingStartedAt() { return processingStartedAt; }
    public Instant cancelledAt() { return cancelledAt; }
    public long version() { return version; }
}
