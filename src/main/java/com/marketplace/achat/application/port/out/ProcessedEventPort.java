package com.marketplace.achat.application.port.out;

import java.time.Instant;
import java.util.UUID;

public interface ProcessedEventPort {

    boolean isProcessed(UUID eventId);

    void markProcessed(UUID eventId, String consumerName, String eventType, String aggregateId, Instant processedAt);
}
