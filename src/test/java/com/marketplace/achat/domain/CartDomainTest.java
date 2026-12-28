package com.marketplace.achat.domain;

import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.cart.CartItem;
import com.marketplace.achat.domain.cart.CartStatus;
import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.IllegalStateTransitionException;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CartDomainTest {

    private final Instant now = Instant.parse("2026-12-26T22:00:00Z");

    @Test
    void guestCartSupportsAddUpdateRemoveAndOwnershipChecks() {
        Cart cart = Cart.createForGuest("guest-session-abc", now, Duration.ofHours(2));

        assertThat(cart.isGuestCart()).isTrue();
        assertThat(cart.isOwnedBy(null, "guest-session-abc")).isTrue();
        assertThat(cart.isOwnedBy(null, "wrong-session")).isFalse();

        CartItem item = cart.addItem(ProductId.of("PROD-1"), Quantity.of(2), true, now);
        assertThat(cart.items()).hasSize(1);
        assertThat(item.quantity().value()).isEqualTo(2);

        // Adding same product merges quantity
        cart.addItem(ProductId.of("PROD-1"), Quantity.of(3), true, now.plusSeconds(10));
        assertThat(cart.items()).singleElement().extracting(i -> i.quantity().value()).isEqualTo(5);

        cart.updateItemQuantity(item.id(), Quantity.of(4), now.plusSeconds(20));
        assertThat(cart.items()).singleElement().extracting(i -> i.quantity().value()).isEqualTo(4);

        cart.removeItem(item.id(), now.plusSeconds(30));
        assertThat(cart.items()).isEmpty();
    }

    @Test
    void nonPurchasableProductCannotBeAddedToCart() {
        Cart cart = Cart.createForCustomer(CustomerId.of(UUID.randomUUID()), now, Duration.ofHours(24));

        assertThatThrownBy(() -> cart.addItem(ProductId.of("PROD-DISC"), Quantity.of(1), false, now))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("not purchasable");
    }

    @Test
    void emptyCartCannotBeCheckedOut() {
        Cart cart = Cart.createForGuest("guest-empty", now, Duration.ofHours(24));

        assertThatThrownBy(() -> cart.ensureReadyForCheckout(now))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("empty cart");
    }

    @Test
    void expiredOrCheckedOutCartCannotBeMutated() {
        Cart cart = Cart.createForGuest("guest-exp", now, Duration.ofMinutes(10));
        cart.addItem(ProductId.of("PROD-1"), Quantity.of(1), true, now);

        assertThatThrownBy(() -> cart.addItem(ProductId.of("PROD-2"), Quantity.of(1), true, now.plus(Duration.ofMinutes(11))))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining("expired");
        assertThat(cart.status()).isEqualTo(CartStatus.EXPIRED);

        Cart active = Cart.createForGuest("guest-checkout", now, Duration.ofHours(1));
        active.addItem(ProductId.of("PROD-1"), Quantity.of(1), true, now);
        active.markCheckedOut(now.plusSeconds(5));
        assertThat(active.status()).isEqualTo(CartStatus.CHECKED_OUT);

        assertThatThrownBy(() -> active.addItem(ProductId.of("PROD-2"), Quantity.of(1), true, now.plusSeconds(10)))
                .isInstanceOf(IllegalStateTransitionException.class);
    }
}
