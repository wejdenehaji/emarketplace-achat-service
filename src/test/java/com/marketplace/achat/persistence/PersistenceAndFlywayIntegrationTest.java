package com.marketplace.achat.persistence;

import com.marketplace.achat.adapter.out.persistence.repository.SpringDataOutboxRepository;
import com.marketplace.achat.application.port.out.CartRepositoryPort;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.GuestAccessGrant;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderLine;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PriceSnapshot;
import com.marketplace.achat.domain.order.TaxSnapshot;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies Flyway migrations (V1 & V2), Hibernate ddl-auto=validate schema consistency,
 * Cart & Order aggregate round-trips, Outbox persistence, and optimistic locking (@Version).
 */
@SpringBootTest
@ActiveProfiles("test")
class PersistenceAndFlywayIntegrationTest {

    @Autowired private CartRepositoryPort cartRepository;
    @Autowired private OrderRepositoryPort orderRepository;
    @Autowired private OutboxPort outboxPort;
    @Autowired private SpringDataOutboxRepository outboxJpaRepository;

    @Test
    void persistsAndReloadsCartAndOrderSnapshotsWithOptimisticLocking() {
        Instant now = Instant.now();

        Cart cart = Cart.createForGuest("sess-" + UUID.randomUUID(), now, Duration.ofHours(2));
        cart.addItem(ProductId.of("PROD-LAPTOP-001"), Quantity.of(2), true, now);
        Cart savedCart = cartRepository.save(cart);

        Cart reloadedCart = cartRepository.findById(savedCart.id()).orElseThrow();
        assertThat(reloadedCart.items()).hasSize(1);
        assertThat(reloadedCart.version()).isEqualTo(0L);

        // Concurrent update on Cart verifies @Version optimistic locking
        Cart copyA = cartRepository.findById(savedCart.id()).orElseThrow();
        Cart copyB = cartRepository.findById(savedCart.id()).orElseThrow();

        copyA.addItem(ProductId.of("PROD-MOUSE-002"), Quantity.of(1), true, now.plusSeconds(5));
        cartRepository.save(copyA); // bumps version to 1

        copyB.addItem(ProductId.of("PROD-BOOK-003"), Quantity.of(1), true, now.plusSeconds(6));
        assertThatThrownBy(() -> cartRepository.save(copyB))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // Order aggregate + immutable snapshots + Outbox persistence
        OrderLine line = OrderLine.create(
                ProductId.of("PROD-LAPTOP-001"),
                "Ultrabook Pro 14",
                "14-inch business laptop",
                Quantity.of(2),
                new PriceSnapshot("Q-PERSIST-1", Money.of("1000.00", "EUR"), Money.of("100.00", "EUR")),
                new TaxSnapshot("TAX-PERSIST-1", new BigDecimal("0.2000"), Money.of("380.00", "EUR"))
        );

        Order order = Order.createPending(
                savedCart.id(),
                null,
                new GuestAccessGrant("a".repeat(64), now.plus(Duration.ofDays(30))),
                "idem-persist-" + UUID.randomUUID(),
                "corr-persist-1",
                new BuyerSnapshot("Nadia Trabelsi", "nadia@example.com", "+21622334455"),
                new AddressSnapshot("5 Rue de France", "Tunis", "1000", "TN"),
                "Q-PERSIST-1",
                "TAX-PERSIST-1",
                List.of(line),
                Money.of("5.00", "EUR"),
                now
        );

        Order savedOrder = orderRepository.save(order);
        outboxPort.enqueueAll(order.pullDomainEvents(), "cause-1");

        Order reloadedOrder = orderRepository.findById(savedOrder.id()).orElseThrow();
        assertThat(reloadedOrder.grandTotal()).isEqualTo(Money.of("2285.00", "EUR"));
        assertThat(reloadedOrder.lines()).hasSize(1);
        assertThat(reloadedOrder.lines().getFirst().productNameSnapshot()).isEqualTo("Ultrabook Pro 14");
        assertThat(reloadedOrder.buyerSnapshot().email()).isEqualTo("nadia@example.com");

        // Verify Outbox row stored
        assertThat(outboxJpaRepository.findByAggregateIdOrderByOccurredAtAsc(savedOrder.id().value()))
                .hasSize(1)
                .first()
                .satisfies(ev -> {
                    assertThat(ev.getEventType()).isEqualTo("OrderSubmitted");
                    assertThat(ev.getPublishedAt()).isNull();
                });

        // Optimistic lock test on Order
        Order staleOrderCopy = orderRepository.findById(savedOrder.id()).orElseThrow();
        reloadedOrder.recordStockReserved("RES-LOCK-1", now.plusSeconds(10));
        Order updatedOrder = orderRepository.save(reloadedOrder);
        assertThat(updatedOrder.status()).isEqualTo(OrderStatus.STOCK_RESERVED);
        assertThat(updatedOrder.version()).isEqualTo(1L);

        staleOrderCopy.recordStockReservationRejected("stale write", now.plusSeconds(11));
        assertThatThrownBy(() -> orderRepository.save(staleOrderCopy))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }
}
