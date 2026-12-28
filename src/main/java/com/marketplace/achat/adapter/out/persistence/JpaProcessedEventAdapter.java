package com.marketplace.achat.adapter.out.persistence;

import com.marketplace.achat.adapter.out.persistence.entity.ProcessedEventJpaEntity;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataProcessedEventRepository;
import com.marketplace.achat.application.port.out.ProcessedEventPort;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class JpaProcessedEventAdapter implements ProcessedEventPort {

    private final SpringDataProcessedEventRepository repository;

    public JpaProcessedEventAdapter(SpringDataProcessedEventRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean isProcessed(UUID eventId) {
        return repository.existsById(eventId);
    }

    @Override
    public void markProcessed(UUID eventId, String consumerName, String eventType, String aggregateId, Instant processedAt) {
        ProcessedEventJpaEntity entity = new ProcessedEventJpaEntity();
        entity.setEventId(eventId);
        entity.setConsumerName(consumerName);
        entity.setEventType(eventType);
        entity.setAggregateId(aggregateId);
        entity.setProcessedAt(processedAt);
        repository.save(entity);
    }
}
