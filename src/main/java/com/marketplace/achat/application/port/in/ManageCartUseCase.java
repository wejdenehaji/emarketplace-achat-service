package com.marketplace.achat.application.port.in;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.CartView;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.cart.CartItemId;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;

public interface ManageCartUseCase {

    CartView createCart(AuthenticatedBuyer actor);

    CartView getCart(CartId cartId, AuthenticatedBuyer actor);

    CartView addItem(CartId cartId, ProductId productId, Quantity quantity, AuthenticatedBuyer actor);

    CartView updateItemQuantity(CartId cartId, CartItemId itemId, Quantity quantity, AuthenticatedBuyer actor);

    void removeItem(CartId cartId, CartItemId itemId, AuthenticatedBuyer actor);

    int expireAbandonedCarts();
}
