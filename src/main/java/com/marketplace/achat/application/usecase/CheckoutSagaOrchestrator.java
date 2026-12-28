package com.marketplace.achat.application.usecase;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.CheckoutCommand;
import com.marketplace.achat.application.dto.CheckoutOutcome;
import com.marketplace.achat.application.dto.OrderView;
import com.marketplace.achat.application.exception.AccessDeniedDomainException;
import com.marketplace.achat.application.exception.IdempotencyConflictException;
import com.marketplace.achat.application.exception.ResourceNotFoundException;
import com.marketplace.achat.application.port.in.SubmitCheckoutUseCase;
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
import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.cart.CartItem;
import com.marketplace.achat.domain.order.GuestAccessGrant;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderLine;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PriceSnapshot;
import com.marketplace.achat.domain.order.TaxSnapshot;
import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Checkout Saga Orchestrator.
 * Uses short local ACID transactions (via TransactionTemplate) per Saga step so external calls
 * to Inventory, Paiement, and Livraison never hold open database transactions and timeouts leave
 * durable PENDING/STOCK_RESERVED records for safe status reconciliation.
 */
@Service
public class CheckoutSagaOrchestrator implements SubmitCheckoutUseCase {

    private static final Logger log = LoggerFactory.getLogger(CheckoutSagaOrchestrator.class);
    private static final Duration RESERVATION_TTL = Duration.ofMinutes(15);
    private static final Duration GUEST_TOKEN_TTL = Duration.ofDays(30);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofDays(7);

    private final CartRepositoryPort cartRepository;
    private final OrderRepositoryPort orderRepository;
    private final OutboxPort outboxPort;
    private final IdempotencyPort idempotencyPort;
    private final ArticleCatalogPort articleCatalogPort;
    private final VentePricingPort ventePricingPort;
    private final ComptabiliteTaxPort comptabiliteTaxPort;
    private final InventoryReservationPort inventoryReservationPort;
    private final PaiementPort paiementPort;
    private final LivraisonFulfilmentPort livraisonFulfilmentPort;
    private final MetricsPort metricsPort;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public CheckoutSagaOrchestrator(
            CartRepositoryPort cartRepository,
            OrderRepositoryPort orderRepository,
            OutboxPort outboxPort,
            IdempotencyPort idempotencyPort,
            ArticleCatalogPort articleCatalogPort,
            VentePricingPort ventePricingPort,
            ComptabiliteTaxPort comptabiliteTaxPort,
            InventoryReservationPort inventoryReservationPort,
            PaiementPort paiementPort,
            LivraisonFulfilmentPort livraisonFulfilmentPort,
            MetricsPort metricsPort,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.cartRepository = cartRepository;
        this.orderRepository = orderRepository;
        this.outboxPort = outboxPort;
        this.idempotencyPort = idempotencyPort;
        this.articleCatalogPort = articleCatalogPort;
        this.ventePricingPort = ventePricingPort;
        this.comptabiliteTaxPort = comptabiliteTaxPort;
        this.inventoryReservationPort = inventoryReservationPort;
        this.paiementPort = paiementPort;
        this.livraisonFulfilmentPort = livraisonFulfilmentPort;
        this.metricsPort = metricsPort;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    @Override
    public CheckoutOutcome submitCheckout(CheckoutCommand command) {
        Instant startedAt = clock.instant();
        validateCommandBasics(command);

        String requestHash = computeRequestHash(command);

        // 1. Idempotency check
        Optional<IdempotencyPort.IdempotencyRecord> existingKey = idempotencyPort.findByKey(command.idempotencyKey());
        if (existingKey.isPresent()) {
            IdempotencyPort.IdempotencyRecord record = existingKey.get();
            if (!record.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different checkout payload"
                );
            }
            Order existingOrder = orderRepository.findByIdempotencyKey(command.idempotencyKey())
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found for idempotency key"));
            verifyReplayAccess(existingOrder, command.actor());
            return new CheckoutOutcome(
                    OrderView.from(existingOrder),
                    existingOrder.status() == OrderStatus.PENDING || existingOrder.status() == OrderStatus.STOCK_RESERVED,
                    existingOrder.status() == OrderStatus.REJECTED,
                    true,
                    null,
                    existingOrder.guestAccessGrant() != null ? existingOrder.guestAccessGrant().expiresAt() : null,
                    "Idempotent replay of existing checkout"
            );
        }

        // 2. Load and validate Cart ownership & readiness
        Cart cart = cartRepository.findById(command.cartId())
                .orElseThrow(() -> new ResourceNotFoundException("Cart not found: " + command.cartId().value()));
        verifyCartOwnership(cart, command.actor());
        cart.ensureReadyForCheckout(clock.instant());

        // 3. Validate products with Article bounded context
        List<CartItem> cartItems = cart.items();
        List<ProductId> productIds = cartItems.stream().map(CartItem::productId).toList();
        Map<ProductId, ArticleCatalogPort.ProductCatalogInfo> products = articleCatalogPort.findProducts(productIds);
        for (CartItem item : cartItems) {
            ArticleCatalogPort.ProductCatalogInfo info = products.get(item.productId());
            if (info == null || !info.activeAndPurchasable()) {
                metricsPort.recordCheckoutOutcome("rejected_product", Duration.between(startedAt, clock.instant()));
                throw new DomainRuleViolationException(
                        "PRODUCT_UNAVAILABLE",
                        "Product " + item.productId().value() + " is missing or discontinued and cannot be ordered"
                );
            }
        }

        // 4. Request fresh commercial quote from Vente bounded context
        CustomerId registeredCustomerId = (command.actor() != null && command.actor().isRegistered())
                ? command.actor().customerId()
                : null;
        List<VentePricingPort.QuoteLineRequest> quoteLines = cartItems.stream()
                .map(i -> new VentePricingPort.QuoteLineRequest(i.productId(), i.quantity()))
                .toList();
        VentePricingPort.PriceQuoteResult quote = ventePricingPort.requestQuote(
                new VentePricingPort.PriceQuoteRequest(quoteLines, registeredCustomerId, command.promotionCode())
        );
        if (quote == null || !quote.isValidAt(clock.instant())) {
            metricsPort.recordCheckoutOutcome("rejected_quote_expired", Duration.between(startedAt, clock.instant()));
            throw new DomainRuleViolationException(
                    "QUOTE_EXPIRED",
                    "Price quote from Vente is expired or invalid; please refresh and retry checkout"
            );
        }

        // 5. Request tax calculation from Comptabilite bounded context
        List<ComptabiliteTaxPort.TaxableLineInput> taxableLines = new ArrayList<>(cartItems.size());
        for (CartItem item : cartItems) {
            VentePricingPort.QuotedLinePrice quoted = quote.linePrices().get(item.productId());
            if (quoted == null) {
                throw new DomainRuleViolationException("Vente quote missing price for product " + item.productId().value());
            }
            Money netTaxableBase = quoted.unitPrice().multiply(item.quantity().value()).subtract(quoted.discountAmount());
            taxableLines.add(new ComptabiliteTaxPort.TaxableLineInput(
                    item.productId(),
                    products.get(item.productId()).taxCategory(),
                    netTaxableBase
            ));
        }
        ComptabiliteTaxPort.TaxCalculationResult taxResult = comptabiliteTaxPort.calculateTaxes(
                new ComptabiliteTaxPort.TaxCalculationRequest(command.deliveryAddressSnapshot(), quote.currency(), taxableLines)
        );

        // Build immutable OrderLine snapshots
        List<OrderLine> orderLines = new ArrayList<>(cartItems.size());
        for (CartItem item : cartItems) {
            ArticleCatalogPort.ProductCatalogInfo product = products.get(item.productId());
            VentePricingPort.QuotedLinePrice quoted = quote.linePrices().get(item.productId());
            ComptabiliteTaxPort.CalculatedLineTax tax = taxResult.lineTaxes().get(item.productId());
            if (tax == null) {
                throw new DomainRuleViolationException("Comptabilite tax result missing product " + item.productId().value());
            }
            orderLines.add(OrderLine.create(
                    item.productId(),
                    product.name(),
                    product.description(),
                    item.quantity(),
                    new PriceSnapshot(quote.quoteId(), quoted.unitPrice(), quoted.discountAmount()),
                    new TaxSnapshot(taxResult.calculationRef(), tax.taxRate(), tax.taxAmount())
            ));
        }

        // Prepare guest access grant if guest checkout (raw token returned ONCE, only SHA-256 hash stored)
        String rawGuestTokenOnce = null;
        GuestAccessGrant guestGrant = null;
        if (registeredCustomerId == null) {
            rawGuestTokenOnce = CryptoSupport.generateSecureToken();
            guestGrant = new GuestAccessGrant(
                    CryptoSupport.sha256Hex(rawGuestTokenOnce),
                    clock.instant().plus(GUEST_TOKEN_TTL)
            );
        }
        final GuestAccessGrant finalGuestGrant = guestGrant;

        // 6. Local ACID Transaction 1: Persist PENDING Order + mark Cart CHECKED_OUT + Idempotency + OrderSubmitted Outbox
        Order pendingOrder = transactionTemplate.execute(status -> {
            Instant now = clock.instant();
            Cart txCart = cartRepository.findById(command.cartId())
                    .orElseThrow(() -> new ResourceNotFoundException("Cart not found: " + command.cartId().value()));
            txCart.markCheckedOut(now);
            cartRepository.save(txCart);

            Order created = Order.createPending(
                    txCart.id(),
                    registeredCustomerId,
                    finalGuestGrant,
                    command.idempotencyKey(),
                    command.correlationId(),
                    command.buyerSnapshot(),
                    command.deliveryAddressSnapshot(),
                    quote.quoteId(),
                    taxResult.calculationRef(),
                    orderLines,
                    quote.deliveryCharge(),
                    now
            );
            Order savedOrder = orderRepository.save(created);
            outboxPort.enqueueAll(created.pullDomainEvents(), command.idempotencyKey());
            idempotencyPort.save(new IdempotencyPort.IdempotencyRecord(
                    command.idempotencyKey(),
                    "CHECKOUT",
                    requestHash,
                    savedOrder.id().value(),
                    202,
                    now,
                    now.plus(IDEMPOTENCY_TTL)
            ));
            return savedOrder;
        });

        // 7. Saga Step: Reserve stock with Inventory bounded context BEFORE authorizing payment
        List<InventoryReservationPort.ReservationItem> reservationItems = pendingOrder.lines().stream()
                .map(line -> new InventoryReservationPort.ReservationItem(line.productId(), line.quantity()))
                .toList();
        InventoryReservationPort.ReservationAttemptResult stockResult = inventoryReservationPort.reserveStock(
                new InventoryReservationPort.StockReservationCommand(
                        pendingOrder.stockReservationRequestId(),
                        pendingOrder.id(),
                        pendingOrder.correlationId(),
                        reservationItems,
                        RESERVATION_TTL
                )
        );

        if (stockResult.outcome() == InventoryReservationPort.ReservationOutcome.REJECTED) {
            metricsPort.recordStockReservation("rejected");
            Order rejectedOrder = transactionTemplate.execute(status -> {
                Order reloaded = orderRepository.findById(pendingOrder.id()).orElseThrow();
                reloaded.recordStockReservationRejected(stockResult.reason(), clock.instant());
                return orderRepository.save(reloaded);
            });
            metricsPort.recordCheckoutOutcome("rejected_stock", Duration.between(startedAt, clock.instant()));
            return new CheckoutOutcome(
                    OrderView.from(rejectedOrder),
                    false,
                    true,
                    false,
                    rawGuestTokenOnce,
                    finalGuestGrant != null ? finalGuestGrant.expiresAt() : null,
                    "Order rejected: stock unavailable (" + stockResult.reason() + "). Payment was not authorized."
            );
        }

        if (stockResult.outcome() == InventoryReservationPort.ReservationOutcome.PENDING_OR_UNKNOWN) {
            metricsPort.recordStockReservation("timeout_pending");
            Order awaitingStock = transactionTemplate.execute(status -> {
                Order reloaded = orderRepository.findById(pendingOrder.id()).orElseThrow();
                reloaded.markStockReservationPending(clock.instant());
                return orderRepository.save(reloaded);
            });
            metricsPort.recordCheckoutOutcome("accepted_pending_stock", Duration.between(startedAt, clock.instant()));
            return new CheckoutOutcome(
                    OrderView.from(awaitingStock),
                    true,
                    false,
                    false,
                    rawGuestTokenOnce,
                    finalGuestGrant != null ? finalGuestGrant.expiresAt() : null,
                    "Checkout accepted; awaiting stock reservation confirmation or reconciliation"
            );
        }

        // Stock reserved -> commit STOCK_RESERVED
        metricsPort.recordStockReservation("reserved");
        Order stockReservedOrder = transactionTemplate.execute(status -> {
            Order reloaded = orderRepository.findById(pendingOrder.id()).orElseThrow();
            reloaded.recordStockReserved(stockResult.reservationId(), clock.instant());
            return orderRepository.save(reloaded);
        });

        // 8. Saga Step: Authorize payment with Paiement bounded context
        PaiementPort.PaymentAttemptResult paymentResult = paiementPort.authorizePayment(
                new PaiementPort.PaymentAuthorizationCommand(
                        stockReservedOrder.paymentAuthorizationRequestId(),
                        stockReservedOrder.id(),
                        stockReservedOrder.correlationId(),
                        stockReservedOrder.grandTotal(),
                        command.paymentMethodToken(),
                        stockReservedOrder.paymentAuthorizationRequestId()
                )
        );

        if (paymentResult.outcome() == PaiementPort.AuthorizationOutcome.PENDING_OR_UNKNOWN) {
            // CRITICAL RULE: Never assume payment timeout means failure; never blindly retry or release stock yet!
            metricsPort.recordPaymentAuthorization("timeout_pending");
            Order awaitingPayment = transactionTemplate.execute(status -> {
                Order reloaded = orderRepository.findById(stockReservedOrder.id()).orElseThrow();
                reloaded.markPaymentAuthorizationPending(clock.instant());
                return orderRepository.save(reloaded);
            });
            log.warn("Payment authorization outcome unknown/timed out for orderId={}; leaving in STOCK_RESERVED/AUTHORIZATION_PENDING for reconciliation",
                    awaitingPayment.id().value());
            metricsPort.recordCheckoutOutcome("accepted_pending_payment", Duration.between(startedAt, clock.instant()));
            return new CheckoutOutcome(
                    OrderView.from(awaitingPayment),
                    true,
                    false,
                    false,
                    rawGuestTokenOnce,
                    finalGuestGrant != null ? finalGuestGrant.expiresAt() : null,
                    "Checkout accepted; payment authorization outcome is pending reconciliation"
            );
        }

        if (paymentResult.outcome() == PaiementPort.AuthorizationOutcome.REJECTED) {
            metricsPort.recordPaymentAuthorization("rejected");
            // Record payment rejected (marks stock RELEASE_PENDING)
            Order compensatingOrder = transactionTemplate.execute(status -> {
                Order reloaded = orderRepository.findById(stockReservedOrder.id()).orElseThrow();
                reloaded.recordPaymentRejected(paymentResult.reasonCode(), clock.instant());
                return orderRepository.save(reloaded);
            });

            // Compensating action: release Inventory stock reservation
            InventoryReservationPort.ReleaseAttemptResult releaseResult = inventoryReservationPort.releaseReservation(
                    compensatingOrder.reservationId(),
                    compensatingOrder.id(),
                    "rel-" + compensatingOrder.id().value(),
                    compensatingOrder.correlationId()
            );

            Order finalRejected = compensatingOrder;
            if (releaseResult.outcome() == InventoryReservationPort.ReleaseOutcome.RELEASED) {
                finalRejected = transactionTemplate.execute(status -> {
                    Order reloaded = orderRepository.findById(compensatingOrder.id()).orElseThrow();
                    reloaded.recordStockReleased(clock.instant());
                    return orderRepository.save(reloaded);
                });
            } else {
                log.warn("Stock release compensation pending reconciliation for payment-rejected orderId={}", compensatingOrder.id().value());
            }

            metricsPort.recordCheckoutOutcome("rejected_payment", Duration.between(startedAt, clock.instant()));
            return new CheckoutOutcome(
                    OrderView.from(finalRejected),
                    false,
                    true,
                    false,
                    rawGuestTokenOnce,
                    finalGuestGrant != null ? finalGuestGrant.expiresAt() : null,
                    "Order rejected: payment authorization failed (" + paymentResult.reasonCode() + "); stock reservation released"
            );
        }

        // 9. Payment authorized -> Commit CONFIRMED + OrderConfirmed & OrderReadyForFulfilment Outbox atomically!
        metricsPort.recordPaymentAuthorization("authorized");
        Order confirmedOrder = transactionTemplate.execute(status -> {
            Instant now = clock.instant();
            Order reloaded = orderRepository.findById(stockReservedOrder.id()).orElseThrow();
            reloaded.recordPaymentAuthorized(paymentResult.paymentId(), now);
            reloaded.confirm(now);
            Order saved = orderRepository.save(reloaded);
            outboxPort.enqueueAll(reloaded.pullDomainEvents(), paymentResult.paymentId());
            return saved;
        });

        // 10. Delivery handoff to Livraison (if Livraison has an outage, order remains CONFIRMED for idempotent retry)
        LivraisonFulfilmentPort.FulfilmentHandoffResult handoffResult = livraisonFulfilmentPort.handoffOrder(
                new LivraisonFulfilmentPort.FulfilmentHandoffCommand(
                        confirmedOrder.fulfilmentHandoffRequestId(),
                        confirmedOrder.id(),
                        confirmedOrder.correlationId(),
                        confirmedOrder.buyerSnapshot(),
                        confirmedOrder.deliveryAddressSnapshot(),
                        confirmedOrder.lines()
                )
        );

        Order finalOrder = confirmedOrder;
        if (handoffResult.outcome() == LivraisonFulfilmentPort.HandoffOutcome.ACCEPTED) {
            finalOrder = transactionTemplate.execute(status -> {
                Order reloaded = orderRepository.findById(confirmedOrder.id()).orElseThrow();
                reloaded.recordDeliveryHandoffAccepted(handoffResult.fulfilmentRef(), clock.instant());
                return orderRepository.save(reloaded);
            });
        } else {
            log.warn("Livraison handoff unavailable for confirmed orderId={}; order remains CONFIRMED with HANDOFF_PENDING for retry",
                    confirmedOrder.id().value());
        }

        metricsPort.recordCheckoutOutcome("confirmed", Duration.between(startedAt, clock.instant()));
        return new CheckoutOutcome(
                OrderView.from(finalOrder),
                false,
                false,
                false,
                rawGuestTokenOnce,
                finalGuestGrant != null ? finalGuestGrant.expiresAt() : null,
                "Order confirmed"
        );
    }

    private void validateCommandBasics(CheckoutCommand command) {
        if (command.idempotencyKey() == null || command.idempotencyKey().isBlank()) {
            throw new DomainRuleViolationException("IDEMPOTENCY_KEY_REQUIRED", "Idempotency-Key header is required for checkout");
        }
        if (command.paymentMethodToken() == null || command.paymentMethodToken().isBlank()) {
            throw new DomainRuleViolationException("PAYMENT_TOKEN_REQUIRED", "A tokenized paymentMethodToken is required");
        }
        // Explicitly reject accidental raw PAN digits (13-19 digits) entering Achat
        String strippedDigits = command.paymentMethodToken().replaceAll("[\\s-]", "");
        if (strippedDigits.matches("\\d{13,19}")) {
            throw new DomainRuleViolationException(
                    "RAW_CARD_DATA_FORBIDDEN",
                    "Raw payment card numbers are strictly forbidden in Achat; supply a Paiement token"
            );
        }
    }

    private void verifyCartOwnership(Cart cart, AuthenticatedBuyer actor) {
        if (actor == null || (!actor.isRegistered() && !actor.admin() && !actor.hasGuestSessionRef())) {
            throw new AccessDeniedDomainException("Authentication or X-Guest-Session-Id is required to check out cart", true);
        }
        if (actor.admin()) {
            return;
        }
        if (!cart.isOwnedBy(actor.customerId(), actor.guestSessionRef())) {
            throw new AccessDeniedDomainException("Caller does not own cart " + cart.id().value(), false);
        }
    }

    private void verifyReplayAccess(Order existingOrder, AuthenticatedBuyer actor) {
        if (actor != null && actor.admin()) {
            return;
        }
        if (existingOrder.customerId() != null) {
            if (actor == null || !existingOrder.isAccessibleByRegisteredCustomer(actor.customerId())) {
                throw new AccessDeniedDomainException("Not authorized to replay this order checkout", false);
            }
        }
    }

    private String computeRequestHash(CheckoutCommand command) {
        String canonical = String.join("|",
                command.cartId().value().toString(),
                command.buyerSnapshot().fullName(),
                command.buyerSnapshot().email(),
                command.buyerSnapshot().phone(),
                command.deliveryAddressSnapshot().formattedSummary(),
                command.paymentMethodToken(),
                command.promotionCode() == null ? "" : command.promotionCode().trim()
        );
        return CryptoSupport.sha256Hex(canonical);
    }
}
