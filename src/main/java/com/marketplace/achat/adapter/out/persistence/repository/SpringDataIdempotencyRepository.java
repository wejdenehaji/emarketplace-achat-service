package com.marketplace.achat.adapter.out.persistence.repository;

import com.marketplace.achat.adapter.out.persistence.entity.IdempotencyRecordJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SpringDataIdempotencyRepository extends JpaRepository<IdempotencyRecordJpaEntity, String> {
}
