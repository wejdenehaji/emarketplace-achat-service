package com.marketplace.achat.domain;

import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.GuestAccessGrant;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderLine;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.PriceSnapshot;
import com.marketplace.achat.domain.order.StockReservationState;
import com.marketplace.achat.domain.order.TaxSnapshot;
import com.marketplace.achat.domain.order.event.OrderCancellationRejectedEvent;
import com.marketplace.achat.domain.order.event.OrderCancelledEvent;
import com.marketplace.achat.domain.order.event.OrderConfirmedEvent;
import com.marketplace.achat.domain.order.event.OrderReadyForFulfilmentEvent;
import com.marketplace.achat.domain.order.event.OrderSubmittedEvent;
import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.DomainEvent;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.IllegalStateTransitionException;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderDomainTest {

    private final Instant now = Instant.parse("2026-12-26T22:30:00Z");

    @Test
    void enforcesOrderTotalsFormulaAndEmitsOrderSubmitted() {
        Order order = createSampleGuestOrder();

        // 2 * 100.00 = 200.00 subtotal - 20.00 discount + 36.00 tax + 5.00 delivery = 221.00
        assertThat(order.subtotal()).isEqualTo(Money.of("200.00", "EUR"));
        assertThat(order.discountTotal()).isEqualTo(Money.of("20.00", "EUR"));
        assertThat(order.taxTotal()).isEqualTo(Money.of("36.00", "EUR"));
        assertThat(order.deliveryCharge()).isEqualTo(Money.of("5.00", "EUR"));
        assertThat(order.grandTotal()).isEqualTo(Money.of("221.00", "EUR"));
        assertThat(order.status()).isEqualTo(OrderStatus.PENDING);

        List<DomainEvent> events = order.pullDomainEvents();
        assertThat(events).singleElement().isInstanceOf(OrderSubmittedEvent.class);
    }

    @Test
    void cannotConfirmBeforeStockReservationAndPaymentAuthorization() {
        Order order = createSampleGuestOrder();
        order.pullDomainEvents();

        assertThatThrownBy(() -> order.confirm(now))
                .isInstanceOf(IllegalStateTransitionException.class);

        order.recordStockReserved("RES-1", now);
        assertThat(order.status()).isEqualTo(OrderStatus.STOCK_RESERVED);

        assertThatThrownBy(() -> order.confirm(now))
                .isInstanceOf(IllegalStateTransitionException.class);

        order.recordPaymentAuthorized("PAY-1", now);
        assertThat(order.status()).isEqualTo(OrderStatus.PAYMENT_AUTHORIZED);

        order.confirm(now);
        assertThat(order.status()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(order.deliveryHandoffState()).isEqualTo(DeliveryHandoffState.HANDOFF_PENDING);

        List<DomainEvent> events = order.pullDomainEvents();
        assertThat(events).hasSize(2);
        assertThat(events.get(0)).isInstanceOf(OrderConfirmedEvent.class);
        assertThat(events.get(1)).isInstanceOf(OrderReadyForFulfilmentEvent.class);
    }

    @Test
    void rejectsEmptyLinesAndGuestOrderWithoutAccessGrant() {
        BuyerSnapshot buyer = new BuyerSnapshot("Alice Doe", "alice@example.com", "+33612345678");
        AddressSnapshot address = new AddressSnapshot("10 Rue de Rivoli", "Paris", "75001", "FR");

        assertThatThrownBy(() -> Order.createPending(
                CartId.newId(), null, new GuestAccessGrant("hash123", now.plusSeconds(3600)),
                "key-1", "corr-1", buyer, address, "Q-1", "T-1", List.of(), Money.zero("EUR"), now))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("at least one order line");

        assertThatThrownBy(() -> Order.createPending(
                CartId.newId(), null, null,
                "key-2", "corr-2", buyer, address, "Q-1", "T-1", List.of(sampleLine()), Money.zero("EUR"), now))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("GuestAccessGrant");
    }

    @Test
    void cancellationBeforeProcessingRequiresCompensationAndEmitsOrderCancelledOnlyWhenComplete() {
        Order order = createSampleGuestOrder();
        order.recordStockReserved("RES-1", now);
        order.recordPaymentAuthorized("PAY-1", now);
        order.confirm(now);
        order.pullDomainEvents();

        boolean accepted = order.requestCancellation("Changed mind", now.plusSeconds(10));
        assertThat(accepted).isTrue();
        assertThat(order.status()).isEqualTo(OrderStatus.CANCELLATION_PENDING);
        assertThat(order.stockReservationState()).isEqualTo(StockReservationState.RELEASE_PENDING);
        assertThat(order.paymentSettlementState()).isEqualTo(PaymentSettlementState.VOID_PENDING);
        order.pullDomainEvents();

        // Only stock released so far -> still CANCELLATION_PENDING, no OrderCancelled yet!
        order.recordStockReleased(now.plusSeconds(20));
        assertThat(order.status()).isEqualTo(OrderStatus.CANCELLATION_PENDING);
        assertThat(order.pullDomainEvents()).isEmpty();

        // Payment voided -> now CANCELLED and OrderCancelled emitted!
        order.recordPaymentVoided(now.plusSeconds(30));
        assertThat(order.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.cancelledAt()).isEqualTo(now.plusSeconds(30));
        assertThat(order.pullDomainEvents()).singleElement().isInstanceOf(OrderCancelledEvent.class);
    }

    @Test
    void cancellationOfCapturedOrderRequiresRefundInsteadOfVoid() {
        Order order = createSampleGuestOrder();
        order.recordStockReserved("RES-2", now);
        order.recordPaymentAuthorized("PAY-2", now);
        order.confirm(now);
        order.recordPaymentCaptured("PAY-2", now.plusSeconds(5));
        order.pullDomainEvents();

        assertThat(order.requestCancellation("Cancel before shipping", now.plusSeconds(10))).isTrue();
        assertThat(order.paymentSettlementState()).isEqualTo(PaymentSettlementState.REFUND_PENDING);

        order.recordStockReleased(now.plusSeconds(15));
        order.recordRefundCompleted(now.plusSeconds(20));
        assertThat(order.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.paymentSettlementState()).isEqualTo(PaymentSettlementState.REFUNDED);
    }

    @Test
    void cancellationAfterFulfilmentStartedIsBlockedAndEmitsOrderCancellationRejected() {
        Order order = createSampleGuestOrder();
        order.recordStockReserved("RES-3", now);
        order.recordPaymentAuthorized("PAY-3", now);
        order.confirm(now);
        order.recordFulfilmentStarted("SHIP-3", now.plusSeconds(5));
        order.pullDomainEvents();

        assertThat(order.status()).isEqualTo(OrderStatus.PROCESSING);
        assertThat(order.isPastCancellationBoundary()).isTrue();

        boolean accepted = order.requestCancellation("Too late", now.plusSeconds(10));
        assertThat(accepted).isFalse();
        assertThat(order.status()).isEqualTo(OrderStatus.PROCESSING); // Legal state preserved!
        assertThat(order.pullDomainEvents()).singleElement().isInstanceOf(OrderCancellationRejectedEvent.class);
    }

    @Test
    void externalEventsCannotMoveOrderBackwards() {
        Order order = createSampleGuestOrder();
        order.recordStockReserved("RES-4", now);
        order.recordPaymentAuthorized("PAY-4", now);
        order.confirm(now);
        order.recordFulfilmentStarted("SHIP-4", now.plusSeconds(5));

        assertThatThrownBy(() -> order.recordStockReservationRejected("late reject", now.plusSeconds(10)))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> order.recordPaymentRejected("late payment reject", now.plusSeconds(10)))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void registeredCustomerOrderForbidsGuestAccessGrant() {
        BuyerSnapshot buyer = new BuyerSnapshot("Bob", "bob@example.com", "+33600000000");
        AddressSnapshot address = new AddressSnapshot("1 Main St", "Lyon", "69001", "FR");

        assertThatThrownBy(() -> Order.createPending(
                CartId.newId(),
                CustomerId.of(UUID.randomUUID()),
                new GuestAccessGrant("unexpected-hash", now.plusSeconds(3600)),
                "k-reg", "c-reg", buyer, address, "Q-1", "T-1",
                List.of(sampleLine()), Money.zero("EUR"), now))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    private Order createSampleGuestOrder() {
        return Order.createPending(
                CartId.newId(),
                null,
                new GuestAccessGrant("sha256-hash-sample", now.plusSeconds(86400)),
                "idem-sample-" + UUID.randomUUID(),
                "corr-sample",
                new BuyerSnapshot("Amine Ben Ali", "amine@example.com", "+21620123456"),
                new AddressSnapshot("12 Avenue Habib Bourguiba", "Tunis", "1001", "TN"),
                "QUOTE-1",
                "TAX-1",
                List.of(sampleLine()),
                Money.of("5.00", "EUR"),
                now
        );
    }

    private OrderLine sampleLine() {
        return OrderLine.create(
                ProductId.of("PROD-1"),
                "Sample Laptop",
                "14-inch laptop",
                Quantity.of(2),
                new PriceSnapshot("QUOTE-1", Money.of("100.00", "EUR"), Money.of("20.00", "EUR")),
                new TaxSnapshot("TAX-1", new BigDecimal("0.2000"), Money.of("36.00", "EUR"))
        );
    }
}
