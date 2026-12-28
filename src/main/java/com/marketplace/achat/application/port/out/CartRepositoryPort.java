package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.cart.CartId;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CartRepositoryPort {

    Cart save(Cart cart);

    Optional<Cart> findById(CartId cartId);

    List<Cart> findActiveExpiredBefore(Instant cutoff);
}
