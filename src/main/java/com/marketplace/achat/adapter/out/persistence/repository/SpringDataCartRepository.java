package com.marketplace.achat.adapter.out.persistence.repository;

import com.marketplace.achat.adapter.out.persistence.entity.CartJpaEntity;
import com.marketplace.achat.domain.cart.CartStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SpringDataCartRepository extends JpaRepository<CartJpaEntity, UUID> {

    List<CartJpaEntity> findByStatusAndExpiresAtBefore(CartStatus status, Instant cutoff);
}
