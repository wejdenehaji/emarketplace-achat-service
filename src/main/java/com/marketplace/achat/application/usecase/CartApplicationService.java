package com.marketplace.achat.application.usecase;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.CartView;
import com.marketplace.achat.application.exception.AccessDeniedDomainException;
import com.marketplace.achat.application.exception.ResourceNotFoundException;
import com.marketplace.achat.application.port.in.ManageCartUseCase;
import com.marketplace.achat.application.port.out.ArticleCatalogPort;
import com.marketplace.achat.application.port.out.CartRepositoryPort;
import com.marketplace.achat.application.port.out.VentePricingPort;
import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.cart.CartItem;
import com.marketplace.achat.domain.cart.CartItemId;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class CartApplicationService implements ManageCartUseCase {

    private static final Logger log = LoggerFactory.getLogger(CartApplicationService.class);
    private static final String PRICE_DISCLAIMER =
            "Indicative prices only (supplied by Vente); authoritative quote and tax are calculated at checkout.";

    private final CartRepositoryPort cartRepository;
    private final ArticleCatalogPort articleCatalogPort;
    private final VentePricingPort ventePricingPort;
    private final Clock clock;

    public CartApplicationService(
            CartRepositoryPort cartRepository,
            ArticleCatalogPort articleCatalogPort,
            VentePricingPort ventePricingPort,
            Clock clock
    ) {
        this.cartRepository = cartRepository;
        this.articleCatalogPort = articleCatalogPort;
        this.ventePricingPort = ventePricingPort;
        this.clock = clock;
    }

    @Override
    @Transactional
    public CartView createCart(AuthenticatedBuyer actor) {
        Instant now = clock.instant();
        Cart cart;
        if (actor != null && actor.isRegistered()) {
            cart = Cart.createForCustomer(actor.customerId(), now, Cart.DEFAULT_TTL);
        } else {
            String guestSessionRef = (actor != null && actor.hasGuestSessionRef())
                    ? actor.guestSessionRef().trim()
                    : CryptoSupport.generateSecureToken();
            cart = Cart.createForGuest(guestSessionRef, now, Duration.ofHours(24));
        }
        Cart saved = cartRepository.save(cart);
        return buildCartView(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public CartView getCart(CartId cartId, AuthenticatedBuyer actor) {
        Cart cart = loadOwnedCart(cartId, actor);
        return buildCartView(cart);
    }

    @Override
    @Transactional
    public CartView addItem(CartId cartId, ProductId productId, Quantity quantity, AuthenticatedBuyer actor) {
        Cart cart = loadOwnedCart(cartId, actor);
        ArticleCatalogPort.ProductCatalogInfo productInfo = articleCatalogPort.findProduct(productId)
                .orElseThrow(() -> new DomainRuleViolationException(
                        "PRODUCT_NOT_FOUND",
                        "Product " + productId.value() + " does not exist in Article catalogue"
                ));

        cart.addItem(productId, quantity, productInfo.activeAndPurchasable(), clock.instant());
        Cart saved = cartRepository.save(cart);
        return buildCartView(saved);
    }

    @Override
    @Transactional
    public CartView updateItemQuantity(CartId cartId, CartItemId itemId, Quantity quantity, AuthenticatedBuyer actor) {
        Cart cart = loadOwnedCart(cartId, actor);
        cart.updateItemQuantity(itemId, quantity, clock.instant());
        Cart saved = cartRepository.save(cart);
        return buildCartView(saved);
    }

    @Override
    @Transactional
    public void removeItem(CartId cartId, CartItemId itemId, AuthenticatedBuyer actor) {
        Cart cart = loadOwnedCart(cartId, actor);
        cart.removeItem(itemId, clock.instant());
        cartRepository.save(cart);
    }

    @Override
    @Transactional
    public int expireAbandonedCarts() {
        Instant now = clock.instant();
        List<Cart> expiredCandidates = cartRepository.findActiveExpiredBefore(now);
        int expiredCount = 0;
        for (Cart cart : expiredCandidates) {
            if (cart.expireIfDue(now)) {
                cartRepository.save(cart);
                expiredCount++;
            }
        }
        if (expiredCount > 0) {
            log.info("Expired {} abandoned active carts", expiredCount);
        }
        return expiredCount;
    }

    private Cart loadOwnedCart(CartId cartId, AuthenticatedBuyer actor) {
        Cart cart = cartRepository.findById(cartId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart not found: " + cartId.value()));

        if (actor == null || (!actor.isRegistered() && !actor.admin() && !actor.hasGuestSessionRef())) {
            throw new AccessDeniedDomainException("Authentication or guest session reference is required to access cart", true);
        }
        if (actor.admin()) {
            return cart;
        }
        if (!cart.isOwnedBy(actor.customerId(), actor.guestSessionRef())) {
            throw new AccessDeniedDomainException("Caller does not own cart " + cartId.value(), false);
        }
        return cart;
    }

    private CartView buildCartView(Cart cart) {
        List<CartItem> items = cart.items();
        if (items.isEmpty()) {
            return new CartView(
                    cart.id().value(),
                    cart.customerId() != null ? cart.customerId().value() : null,
                    cart.guestSessionRef(),
                    cart.status(),
                    List.of(),
                    true,
                    "EUR",
                    BigDecimal.ZERO.setScale(2),
                    PRICE_DISCLAIMER,
                    cart.createdAt(),
                    cart.updatedAt(),
                    cart.expiresAt()
            );
        }

        List<ProductId> productIds = items.stream().map(CartItem::productId).toList();
        Map<ProductId, ArticleCatalogPort.ProductCatalogInfo> catalogMap = Map.of();
        try {
            catalogMap = articleCatalogPort.findProducts(productIds);
        } catch (RuntimeException ex) {
            log.warn("Unable to fetch indicative product metadata from Article for cart {}: {}", cart.id().value(), ex.getMessage());
        }

        VentePricingPort.PriceQuoteResult quote = null;
        try {
            List<VentePricingPort.QuoteLineRequest> quoteLines = items.stream()
                    .map(i -> new VentePricingPort.QuoteLineRequest(i.productId(), i.quantity()))
                    .toList();
            quote = ventePricingPort.requestQuote(new VentePricingPort.PriceQuoteRequest(quoteLines, cart.customerId(), null));
        } catch (RuntimeException ex) {
            log.warn("Unable to fetch indicative pricing from Vente for cart {}: {}", cart.id().value(), ex.getMessage());
        }

        final Map<ProductId, ArticleCatalogPort.ProductCatalogInfo> finalCatalog = catalogMap;
        final VentePricingPort.PriceQuoteResult finalQuote = quote;
        boolean pricingAvailable = finalQuote != null;
        Money subtotal = pricingAvailable ? Money.zero(finalQuote.currency()) : null;

        List<CartView.CartItemView> itemViews = new java.util.ArrayList<>(items.size());
        for (CartItem item : items) {
            ArticleCatalogPort.ProductCatalogInfo info = finalCatalog.get(item.productId());
            String productName = info != null ? info.name() : item.productId().value();

            BigDecimal unitPrice = null;
            BigDecimal lineSubtotal = null;
            if (pricingAvailable && finalQuote.linePrices().containsKey(item.productId())) {
                VentePricingPort.QuotedLinePrice quoted = finalQuote.linePrices().get(item.productId());
                Money lineGross = quoted.unitPrice().multiply(item.quantity().value()).subtract(quoted.discountAmount());
                unitPrice = quoted.unitPrice().amount();
                lineSubtotal = lineGross.amount();
                subtotal = subtotal.add(lineGross);
            }
            itemViews.add(new CartView.CartItemView(
                    item.id().value(),
                    item.productId().value(),
                    productName,
                    item.quantity().value(),
                    unitPrice,
                    lineSubtotal
            ));
        }

        return new CartView(
                cart.id().value(),
                cart.customerId() != null ? cart.customerId().value() : null,
                cart.guestSessionRef(),
                cart.status(),
                itemViews,
                pricingAvailable,
                pricingAvailable ? finalQuote.currency().getCurrencyCode() : null,
                pricingAvailable ? subtotal.amount() : null,
                PRICE_DISCLAIMER,
                cart.createdAt(),
                cart.updatedAt(),
                cart.expiresAt()
        );
    }
}
