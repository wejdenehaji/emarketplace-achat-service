package com.marketplace.achat.adapter.out.persistence.mapper;

import com.marketplace.achat.adapter.out.persistence.entity.CartItemJpaEntity;
import com.marketplace.achat.adapter.out.persistence.entity.CartJpaEntity;
import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.cart.CartItem;
import com.marketplace.achat.domain.cart.CartItemId;
import com.marketplace.achat.domain.shared.CustomerId;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class CartPersistenceMapper {

    public CartJpaEntity toNewEntity(Cart cart) {
        CartJpaEntity entity = new CartJpaEntity();
        entity.setCartId(cart.id().value());
        entity.setCustomerId(cart.customerId() != null ? cart.customerId().value() : null);
        entity.setGuestSessionRef(cart.guestSessionRef());
        entity.setStatus(cart.status());
        entity.setCreatedAt(cart.createdAt());
        entity.setUpdatedAt(cart.updatedAt());
        entity.setExpiresAt(cart.expiresAt());
        entity.setVersion(null); // Hibernate initializes version to 0 on INSERT
        syncItems(entity, cart);
        return entity;
    }

    public void updateManagedEntity(CartJpaEntity managed, Cart cart) {
        managed.setStatus(cart.status());
        managed.setUpdatedAt(cart.updatedAt());
        managed.setExpiresAt(cart.expiresAt());
        syncItems(managed, cart);
    }

    public Cart toDomain(CartJpaEntity entity) {
        List<CartItem> items = entity.getItems().stream()
                .map(i -> CartItem.reconstitute(
                        CartItemId.of(i.getCartItemId()),
                        ProductId.of(i.getProductId()),
                        Quantity.of(i.getQuantity())
                ))
                .toList();

        return Cart.reconstitute(
                CartId.of(entity.getCartId()),
                entity.getCustomerId() != null ? CustomerId.of(entity.getCustomerId()) : null,
                entity.getGuestSessionRef(),
                entity.getStatus(),
                items,
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getExpiresAt(),
                entity.getVersion() != null ? entity.getVersion() : 0L
        );
    }

    private void syncItems(CartJpaEntity entity, Cart cart) {
        entity.getItems().clear();
        for (CartItem item : cart.items()) {
            CartItemJpaEntity itemEntity = new CartItemJpaEntity();
            itemEntity.setCartItemId(item.id().value());
            itemEntity.setCart(entity);
            itemEntity.setProductId(item.productId().value());
            itemEntity.setQuantity(item.quantity().value());
            entity.getItems().add(itemEntity);
        }
    }
}
