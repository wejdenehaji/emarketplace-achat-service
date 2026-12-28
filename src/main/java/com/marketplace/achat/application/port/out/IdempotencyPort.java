package com.marketplace.achat.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface IdempotencyPort {

    record IdempotencyRecord(
            String idempotencyKey,
            String operation,
            String requestHash,
            UUID resourceId,
            int httpStatus,
            Instant createdAt,
            Instant expiresAt
    ) {}

    Optional<IdempotencyRecord> findByKey(String idempotencyKey);

    void save(IdempotencyRecord record);
}
