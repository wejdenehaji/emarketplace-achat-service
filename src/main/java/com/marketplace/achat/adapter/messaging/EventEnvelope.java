package com.marketplace.achat.adapter.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * Standard published/consumed event envelope matching the specification contract.
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String producer,
        UUID aggregateId,
        String correlationId,
        String causationId,
        T payload
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final String ACHAT_PRODUCER = "achat-service";
}
