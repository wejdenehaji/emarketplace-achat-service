package com.marketplace.achat.adapter.out.persistence.repository;

import com.marketplace.achat.adapter.out.persistence.entity.OutboxEventJpaEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SpringDataOutboxRepository extends JpaRepository<OutboxEventJpaEntity, UUID> {

    List<OutboxEventJpaEntity> findByPublishedAtIsNullAndRetryCountLessThanOrderByOccurredAtAsc(
            int maxRetries,
            Pageable pageable
    );

    long countByPublishedAtIsNull();

    @Query("SELECT MIN(e.occurredAt) FROM OutboxEventJpaEntity e WHERE e.publishedAt IS NULL")
    Optional<Instant> findOldestUnpublishedOccurredAt();

    List<OutboxEventJpaEntity> findByAggregateIdOrderByOccurredAtAsc(UUID aggregateId);
}
