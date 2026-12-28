package com.marketplace.achat.domain.cart;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;

import java.util.Objects;

/**
 * Entity within the Cart aggregate. Can only be mutated through {@link Cart}.
 */
public final class CartItem {

    private final CartItemId id;
    private final ProductId productId;
    private Quantity quantity;

    CartItem(CartItemId id, ProductId productId, Quantity quantity) {
        if (id == null) {
            throw new DomainRuleViolationException("CartItemId must not be null");
        }
        if (productId == null) {
            throw new DomainRuleViolationException("ProductId must not be null");
        }
        if (quantity == null) {
            throw new DomainRuleViolationException("Quantity must not be null");
        }
        this.id = id;
        this.productId = productId;
        this.quantity = quantity;
    }

    public static CartItem reconstitute(CartItemId id, ProductId productId, Quantity quantity) {
        return new CartItem(id, productId, quantity);
    }

    void changeQuantity(Quantity newQuantity) {
        if (newQuantity == null) {
            throw new DomainRuleViolationException("New quantity must not be null");
        }
        this.quantity = newQuantity;
    }

    void increaseQuantity(Quantity additional) {
        this.quantity = this.quantity.add(additional);
    }

    public CartItemId id() {
        return id;
    }

    public ProductId productId() {
        return productId;
    }

    public Quantity quantity() {
        return quantity;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CartItem cartItem)) return false;
        return id.equals(cartItem.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
