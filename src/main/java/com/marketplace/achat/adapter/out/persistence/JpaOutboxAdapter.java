package com.marketplace.achat.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.achat.adapter.messaging.EventEnvelope;
import com.marketplace.achat.adapter.out.persistence.entity.OutboxEventJpaEntity;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataOutboxRepository;
import com.marketplace.achat.application.port.out.OutboxPort;
import com.marketplace.achat.domain.shared.DomainEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

@Component
public class JpaOutboxAdapter implements OutboxPort {

    private final SpringDataOutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final String ordersEventsTopic;

    public JpaOutboxAdapter(
            SpringDataOutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            @Value("${achat.kafka.topics.orders-events:achat.orders.events}") String ordersEventsTopic
    ) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.ordersEventsTopic = ordersEventsTopic;
    }

    @Override
    public void enqueue(DomainEvent event, String causationId) {
        EventEnvelope<DomainEvent> envelope = new EventEnvelope<>(
                event.eventId(),
                event.eventType(),
                EventEnvelope.CURRENT_SCHEMA_VERSION,
                event.occurredAt(),
                EventEnvelope.ACHAT_PRODUCER,
                event.aggregateId(),
                event.correlationId(),
                causationId,
                event
        );
        String json;
        try {
            json = objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize Outbox EventEnvelope for " + event.eventType(), ex);
        }

        OutboxEventJpaEntity entity = new OutboxEventJpaEntity();
        entity.setEventId(event.eventId());
        entity.setAggregateId(event.aggregateId());
        entity.setEventType(event.eventType());
        entity.setTopic(ordersEventsTopic);
        entity.setSchemaVersion(EventEnvelope.CURRENT_SCHEMA_VERSION);
        entity.setCorrelationId(event.correlationId());
        entity.setCausationId(causationId);
        entity.setPayload(json);
        entity.setOccurredAt(event.occurredAt());
        entity.setPublishedAt(null);
        entity.setRetryCount(0);

        outboxRepository.save(entity);
    }

    @Override
    public long countUnpublished() {
        return outboxRepository.countByPublishedAtIsNull();
    }

    @Override
    public Optional<Instant> findOldestUnpublishedOccurredAt() {
        return outboxRepository.findOldestUnpublishedOccurredAt();
    }
}
