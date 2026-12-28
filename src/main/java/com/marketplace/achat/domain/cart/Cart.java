package com.marketplace.achat.domain.cart;

import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.IllegalStateTransitionException;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Cart Aggregate Root.
 * Owns mutable pre-checkout product selections for either a registered customer or a guest session.
 * Does NOT hold authoritative prices, stock reservations, or payment commitments.
 */
public final class Cart {

    public static final int MAX_DISTINCT_ITEMS = 100;
    public static final Duration DEFAULT_TTL = Duration.ofHours(24);

    private final CartId id;
    private final CustomerId customerId;
    private final String guestSessionRef;
    private CartStatus status;
    private final Map<ProductId, CartItem> itemsByProduct;
    private final Instant createdAt;
    private Instant updatedAt;
    private final Instant expiresAt;
    private final long version;

    private Cart(
            CartId id,
            CustomerId customerId,
            String guestSessionRef,
            CartStatus status,
            Collection<CartItem> items,
            Instant createdAt,
            Instant updatedAt,
            Instant expiresAt,
            long version
    ) {
        if (id == null) {
            throw new DomainRuleViolationException("CartId must not be null");
        }
        boolean hasCustomer = customerId != null;
        boolean hasGuestRef = guestSessionRef != null && !guestSessionRef.isBlank();
        if (hasCustomer == hasGuestRef) {
            throw new DomainRuleViolationException(
                    "Cart must belong to either a registered CustomerId or a guest session reference (exclusively)"
            );
        }
        if (status == null) {
            throw new DomainRuleViolationException("CartStatus must not be null");
        }
        if (createdAt == null || updatedAt == null || expiresAt == null) {
            throw new DomainRuleViolationException("Cart timestamps must not be null");
        }
        this.id = id;
        this.customerId = customerId;
        this.guestSessionRef = hasGuestRef ? guestSessionRef.trim() : null;
        this.status = status;
        this.itemsByProduct = new LinkedHashMap<>();
        if (items != null) {
            for (CartItem item : items) {
                this.itemsByProduct.put(item.productId(), item);
            }
        }
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.expiresAt = expiresAt;
        this.version = version;
    }

    public static Cart createForCustomer(CustomerId customerId, Instant now, Duration ttl) {
        if (customerId == null) {
            throw new DomainRuleViolationException("Registered cart requires a non-null CustomerId");
        }
        Duration effectiveTtl = ttl != null ? ttl : DEFAULT_TTL;
        return new Cart(CartId.newId(), customerId, null, CartStatus.ACTIVE, List.of(), now, now, now.plus(effectiveTtl), 0L);
    }

    public static Cart createForGuest(String guestSessionRef, Instant now, Duration ttl) {
        if (guestSessionRef == null || guestSessionRef.isBlank()) {
            throw new DomainRuleViolationException("Guest cart requires a non-blank guestSessionRef");
        }
        Duration effectiveTtl = ttl != null ? ttl : DEFAULT_TTL;
        return new Cart(CartId.newId(), null, guestSessionRef, CartStatus.ACTIVE, List.of(), now, now, now.plus(effectiveTtl), 0L);
    }

    public static Cart reconstitute(
            CartId id,
            CustomerId customerId,
            String guestSessionRef,
            CartStatus status,
            Collection<CartItem> items,
            Instant createdAt,
            Instant updatedAt,
            Instant expiresAt,
            long version
    ) {
        return new Cart(id, customerId, guestSessionRef, status, items, createdAt, updatedAt, expiresAt, version);
    }

    public CartItem addItem(ProductId productId, Quantity quantity, boolean productPurchasable, Instant now) {
        requireActiveAndNotExpired(now);
        if (!productPurchasable) {
            throw new DomainRuleViolationException(
                    "PRODUCT_NOT_PURCHASABLE",
                    "Product " + productId.value() + " is not purchasable and cannot be added to cart"
            );
        }
        CartItem existing = itemsByProduct.get(productId);
        if (existing != null) {
            existing.increaseQuantity(quantity);
            this.updatedAt = now;
            return existing;
        }
        if (itemsByProduct.size() >= MAX_DISTINCT_ITEMS) {
            throw new DomainRuleViolationException("Cart cannot contain more than " + MAX_DISTINCT_ITEMS + " distinct products");
        }
        CartItem created = new CartItem(CartItemId.newId(), productId, quantity);
        itemsByProduct.put(productId, created);
        this.updatedAt = now;
        return created;
    }

    public CartItem updateItemQuantity(CartItemId itemId, Quantity newQuantity, Instant now) {
        requireActiveAndNotExpired(now);
        CartItem item = findItemById(itemId)
                .orElseThrow(() -> new DomainRuleViolationException("CART_ITEM_NOT_FOUND", "Cart item not found: " + itemId.value()));
        item.changeQuantity(newQuantity);
        this.updatedAt = now;
        return item;
    }

    public void removeItem(CartItemId itemId, Instant now) {
        requireActiveAndNotExpired(now);
        CartItem item = findItemById(itemId)
                .orElseThrow(() -> new DomainRuleViolationException("CART_ITEM_NOT_FOUND", "Cart item not found: " + itemId.value()));
        itemsByProduct.remove(item.productId());
        this.updatedAt = now;
    }

    public void ensureReadyForCheckout(Instant now) {
        requireActiveAndNotExpired(now);
        if (itemsByProduct.isEmpty()) {
            throw new DomainRuleViolationException("EMPTY_CART", "Cannot submit checkout with an empty cart");
        }
    }

    public void markCheckedOut(Instant now) {
        ensureReadyForCheckout(now);
        this.status = CartStatus.CHECKED_OUT;
        this.updatedAt = now;
    }

    public boolean expireIfDue(Instant now) {
        if (this.status == CartStatus.ACTIVE && isExpiredAt(now)) {
            this.status = CartStatus.EXPIRED;
            this.updatedAt = now;
            return true;
        }
        return false;
    }

    public boolean isOwnedBy(CustomerId authenticatedCustomerId, String presentedGuestSessionRef) {
        if (this.customerId != null) {
            return this.customerId.equals(authenticatedCustomerId);
        }
        return this.guestSessionRef != null
                && presentedGuestSessionRef != null
                && this.guestSessionRef.equals(presentedGuestSessionRef.trim());
    }

    public boolean isGuestCart() {
        return customerId == null;
    }

    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public Optional<CartItem> findItemById(CartItemId itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        return itemsByProduct.values().stream()
                .filter(item -> item.id().equals(itemId))
                .findFirst();
    }

    private void requireActiveAndNotExpired(Instant now) {
        if (this.status != CartStatus.ACTIVE) {
            throw new IllegalStateTransitionException("Cart " + id.value() + " is not ACTIVE (current status: " + status + ")");
        }
        if (isExpiredAt(now)) {
            this.status = CartStatus.EXPIRED;
            this.updatedAt = now;
            throw new IllegalStateTransitionException("CART_EXPIRED", "Cart " + id.value() + " has expired");
        }
    }

    public CartId id() {
        return id;
    }

    public CustomerId customerId() {
        return customerId;
    }

    public String guestSessionRef() {
        return guestSessionRef;
    }

    public CartStatus status() {
        return status;
    }

    public List<CartItem> items() {
        return List.copyOf(itemsByProduct.values());
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public long version() {
        return version;
    }
}
