package com.marketplace.achat.application;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.CheckoutCommand;
import com.marketplace.achat.application.dto.CheckoutOutcome;
import com.marketplace.achat.application.dto.WorkflowReconciliationReport;
import com.marketplace.achat.application.port.out.ArticleCatalogPort;
import com.marketplace.achat.application.port.out.CartRepositoryPort;
import com.marketplace.achat.application.port.out.ComptabiliteTaxPort;
import com.marketplace.achat.application.port.out.IdempotencyPort;
import com.marketplace.achat.application.port.out.InventoryReservationPort;
import com.marketplace.achat.application.port.out.LivraisonFulfilmentPort;
import com.marketplace.achat.application.port.out.MetricsPort;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import com.marketplace.achat.application.port.out.PaiementPort;
import com.marketplace.achat.application.port.out.VentePricingPort;
import com.marketplace.achat.application.usecase.CheckoutSagaOrchestrator;
import com.marketplace.achat.application.usecase.WorkflowReconciliationService;
import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.DeliveryHandoffState;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PaymentSettlementState;
import com.marketplace.achat.domain.order.StockReservationState;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Focused Saga orchestration & compensation unit tests verifying exact call sequencing and invariants.
 */
@ExtendWith(MockitoExtension.class)
class CheckoutAndCancellationSagaUnitTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T22:00:00Z");
    private static final Currency EUR = Currency.getInstance("EUR");
    private static final ProductId PROD_1 = ProductId.of("PROD-LAPTOP-001");

    @Mock private CartRepositoryPort cartRepository;
    @Mock private OrderRepositoryPort orderRepository;
    @Mock private OutboxPort outboxPort;
    @Mock private IdempotencyPort idempotencyPort;
    @Mock private ArticleCatalogPort articleCatalogPort;
    @Mock private VentePricingPort ventePricingPort;
    @Mock private ComptabiliteTaxPort comptabiliteTaxPort;
    @Mock private InventoryReservationPort inventoryReservationPort;
    @Mock private PaiementPort paiementPort;
    @Mock private LivraisonFulfilmentPort livraisonFulfilmentPort;
    @Mock private MetricsPort metricsPort;

    private CheckoutSagaOrchestrator orchestrator;
    private WorkflowReconciliationService reconciliationService;
    private AtomicReference<Order> storedOrder;
    private Cart activeCart;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        TransactionTemplate immediateTx = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction((TransactionStatus) null);
            }
        };

        orchestrator = new CheckoutSagaOrchestrator(
                cartRepository, orderRepository, outboxPort, idempotencyPort,
                articleCatalogPort, ventePricingPort, comptabiliteTaxPort,
                inventoryReservationPort, paiementPort, livraisonFulfilmentPort,
                metricsPort, immediateTx, clock
        );
        reconciliationService = new WorkflowReconciliationService(
                orderRepository, outboxPort, inventoryReservationPort,
                paiementPort, livraisonFulfilmentPort, immediateTx, clock
        );

        activeCart = Cart.createForGuest("guest-sess-1", FIXED_NOW, Duration.ofHours(2));
        activeCart.addItem(PROD_1, Quantity.of(1), true, FIXED_NOW);
        storedOrder = new AtomicReference<>();

        lenient().when(idempotencyPort.findByKey(anyString())).thenReturn(Optional.empty());
        lenient().when(cartRepository.findById(activeCart.id())).thenReturn(Optional.of(activeCart));
        lenient().when(cartRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(orderRepository.save(any())).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            storedOrder.set(o);
            return o;
        });
        lenient().when(orderRepository.findById(any(OrderId.class)))
                .thenAnswer(inv -> Optional.ofNullable(storedOrder.get()));

        lenient().when(articleCatalogPort.findProducts(any())).thenReturn(Map.of(
                PROD_1, new ArticleCatalogPort.ProductCatalogInfo(PROD_1, "Laptop", "Desc", "STANDARD", true)
        ));
        lenient().when(ventePricingPort.requestQuote(any())).thenReturn(new VentePricingPort.PriceQuoteResult(
                "Q-1", EUR,
                Map.of(PROD_1, new VentePricingPort.QuotedLinePrice(PROD_1, Money.of("100.00", EUR), Money.zero(EUR))),
                Money.of("5.00", EUR),
                FIXED_NOW.plus(Duration.ofMinutes(15))
        ));
        lenient().when(comptabiliteTaxPort.calculateTaxes(any())).thenReturn(new ComptabiliteTaxPort.TaxCalculationResult(
                "T-1", "HALF_UP",
                Map.of(PROD_1, new ComptabiliteTaxPort.CalculatedLineTax(PROD_1, new BigDecimal("0.2000"), Money.of("20.00", EUR)))
        ));
    }

    @Test
    void stockUnavailableRejectsOrderAndNeverCallsPaiement() {
        when(inventoryReservationPort.reserveStock(any()))
                .thenReturn(InventoryReservationPort.ReservationAttemptResult.rejected("OUT_OF_STOCK"));

        CheckoutOutcome outcome = orchestrator.submitCheckout(sampleCommand("idem-stock-reject"));

        assertThat(outcome.rejected()).isTrue();
        assertThat(outcome.order().status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(outcome.order().stockReservationState()).isEqualTo(StockReservationState.REJECTED);
        verify(paiementPort, never()).authorizePayment(any());
        verify(livraisonFulfilmentPort, never()).handoffOrder(any());
    }

    @Test
    void paymentRejectionCompensatesByReleasingInventoryReservation() {
        when(inventoryReservationPort.reserveStock(any()))
                .thenReturn(InventoryReservationPort.ReservationAttemptResult.reserved("RES-123", FIXED_NOW.plusSeconds(900)));
        when(paiementPort.authorizePayment(any()))
                .thenReturn(PaiementPort.PaymentAttemptResult.rejected("INSUFFICIENT_FUNDS"));
        when(inventoryReservationPort.releaseReservation(any(), any(), any(), any()))
                .thenReturn(InventoryReservationPort.ReleaseAttemptResult.released());

        CheckoutOutcome outcome = orchestrator.submitCheckout(sampleCommand("idem-pay-reject"));

        assertThat(outcome.rejected()).isTrue();
        assertThat(outcome.order().status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(outcome.order().stockReservationState()).isEqualTo(StockReservationState.RELEASED);
        assertThat(outcome.order().paymentSettlementState()).isEqualTo(PaymentSettlementState.REJECTED);
        verify(inventoryReservationPort, times(1)).releaseReservation(anyString(), any(), anyString(), anyString());
    }

    @Test
    void paymentTimeoutKeepsOrderPendingAndReconciliationConfirmsWithoutDuplicateCharge() {
        when(inventoryReservationPort.reserveStock(any()))
                .thenReturn(InventoryReservationPort.ReservationAttemptResult.reserved("RES-456", FIXED_NOW.plusSeconds(900)));
        when(paiementPort.authorizePayment(any()))
                .thenReturn(PaiementPort.PaymentAttemptResult.pendingOrUnknown("READ_TIMEOUT"));

        CheckoutOutcome outcome = orchestrator.submitCheckout(sampleCommand("idem-pay-timeout"));

        assertThat(outcome.asynchronousPending()).isTrue();
        assertThat(outcome.rejected()).isFalse();
        assertThat(outcome.order().status()).isEqualTo(OrderStatus.STOCK_RESERVED);
        assertThat(outcome.order().paymentSettlementState()).isEqualTo(PaymentSettlementState.AUTHORIZATION_PENDING);
        verify(inventoryReservationPort, never()).releaseReservation(any(), any(), any(), any());

        // Reconciliation queries Paiement by deterministic request ID -> discovers authorization succeeded!
        Order stuckOrder = storedOrder.get();
        when(paiementPort.findPaymentByRequestId(stuckOrder.paymentAuthorizationRequestId()))
                .thenReturn(Optional.of(new PaiementPort.PaymentStatusSnapshot(
                        stuckOrder.paymentAuthorizationRequestId(), "PAY-789",
                        PaiementPort.AuthorizationOutcome.AUTHORIZED, false, false, false, null
                )));
        when(livraisonFulfilmentPort.handoffOrder(any()))
                .thenReturn(LivraisonFulfilmentPort.FulfilmentHandoffResult.accepted("SHIP-789"));

        WorkflowReconciliationReport.OrderReconciliationEntry entry = reconciliationService.reconcileOrder(stuckOrder.id());

        assertThat(entry.currentStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(storedOrder.get().paymentId()).isEqualTo("PAY-789");
        assertThat(storedOrder.get().deliveryHandoffState()).isEqualTo(DeliveryHandoffState.ACCEPTED);
        // Critical financial invariant: authorizePayment was called ONLY ONCE (never blindly retried!)
        verify(paiementPort, times(1)).authorizePayment(any());
    }

    @Test
    void livraisonOutageLeavesOrderConfirmedAndReconciliationRetriesHandoff() {
        when(inventoryReservationPort.reserveStock(any()))
                .thenReturn(InventoryReservationPort.ReservationAttemptResult.reserved("RES-777", FIXED_NOW.plusSeconds(900)));
        when(paiementPort.authorizePayment(any()))
                .thenReturn(PaiementPort.PaymentAttemptResult.authorized("PAY-777"));
        when(livraisonFulfilmentPort.handoffOrder(any()))
                .thenReturn(LivraisonFulfilmentPort.FulfilmentHandoffResult.pendingRetry("503_UNAVAILABLE"));

        CheckoutOutcome outcome = orchestrator.submitCheckout(sampleCommand("idem-deliv-outage"));

        assertThat(outcome.order().status()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(outcome.order().deliveryHandoffState()).isEqualTo(DeliveryHandoffState.HANDOFF_PENDING);

        // Livraison recovers -> reconciliation succeeds idempotently
        when(livraisonFulfilmentPort.handoffOrder(any()))
                .thenReturn(LivraisonFulfilmentPort.FulfilmentHandoffResult.accepted("SHIP-RECOVERED"));
        WorkflowReconciliationReport.OrderReconciliationEntry entry =
                reconciliationService.reconcileOrder(storedOrder.get().id());

        assertThat(entry.currentStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(storedOrder.get().deliveryHandoffState()).isEqualTo(DeliveryHandoffState.ACCEPTED);
        assertThat(storedOrder.get().fulfilmentRef()).isEqualTo("SHIP-RECOVERED");
    }

    private CheckoutCommand sampleCommand(String idempotencyKey) {
        return new CheckoutCommand(
                activeCart.id(),
                idempotencyKey,
                "corr-unit-1",
                new BuyerSnapshot("Sara Mansour", "sara@example.com", "+21655112233"),
                new AddressSnapshot("42 Rue de Marseille", "Tunis", "1002", "TN"),
                "pm_tok_valid_123",
                null,
                AuthenticatedBuyer.guest("guest-sess-1", null)
        );
    }
}
