package com.marketplace.achat.domain.shared;

import java.time.Instant;
import java.util.UUID;

public interface DomainEvent {

    UUID eventId();

    String eventType();

    UUID aggregateId();

    String correlationId();

    Instant occurredAt();
}
