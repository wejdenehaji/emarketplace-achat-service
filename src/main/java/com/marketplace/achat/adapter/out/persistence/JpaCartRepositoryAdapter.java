package com.marketplace.achat.adapter.out.persistence;

import com.marketplace.achat.adapter.out.persistence.entity.CartJpaEntity;
import com.marketplace.achat.adapter.out.persistence.mapper.CartPersistenceMapper;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataCartRepository;
import com.marketplace.achat.application.port.out.CartRepositoryPort;
import com.marketplace.achat.domain.cart.Cart;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.cart.CartStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
public class JpaCartRepositoryAdapter implements CartRepositoryPort {

    private final SpringDataCartRepository repository;
    private final CartPersistenceMapper mapper;

    public JpaCartRepositoryAdapter(SpringDataCartRepository repository, CartPersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    public Cart save(Cart cart) {
        Optional<CartJpaEntity> existing = repository.findById(cart.id().value());
        CartJpaEntity saved;
        if (existing.isEmpty()) {
            saved = repository.saveAndFlush(mapper.toNewEntity(cart));
        } else {
            CartJpaEntity managed = existing.get();
            if (!Objects.equals(managed.getVersion(), cart.version())) {
                throw new ObjectOptimisticLockingFailureException(CartJpaEntity.class, cart.id().value());
            }
            mapper.updateManagedEntity(managed, cart);
            saved = repository.saveAndFlush(managed);
        }
        return mapper.toDomain(saved);
    }

    @Override
    public Optional<Cart> findById(CartId cartId) {
        return repository.findById(cartId.value()).map(mapper::toDomain);
    }

    @Override
    public List<Cart> findActiveExpiredBefore(Instant cutoff) {
        return repository.findByStatusAndExpiresAtBefore(CartStatus.ACTIVE, cutoff).stream()
                .map(mapper::toDomain)
                .toList();
    }
}
