package com.marketplace.achat.adapter.out.persistence;

import com.marketplace.achat.adapter.out.persistence.entity.IdempotencyRecordJpaEntity;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataIdempotencyRepository;
import com.marketplace.achat.application.port.out.IdempotencyPort;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class JpaIdempotencyAdapter implements IdempotencyPort {

    private final SpringDataIdempotencyRepository repository;

    public JpaIdempotencyAdapter(SpringDataIdempotencyRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<IdempotencyRecord> findByKey(String idempotencyKey) {
        return repository.findById(idempotencyKey)
                .map(e -> new IdempotencyRecord(
                        e.getIdempotencyKey(),
                        e.getOperation(),
                        e.getRequestHash(),
                        e.getResourceId(),
                        e.getHttpStatus(),
                        e.getCreatedAt(),
                        e.getExpiresAt()
                ));
    }

    @Override
    public void save(IdempotencyRecord record) {
        IdempotencyRecordJpaEntity entity = new IdempotencyRecordJpaEntity();
        entity.setIdempotencyKey(record.idempotencyKey());
        entity.setOperation(record.operation());
        entity.setRequestHash(record.requestHash());
        entity.setResourceId(record.resourceId());
        entity.setHttpStatus(record.httpStatus());
        entity.setCreatedAt(record.createdAt());
        entity.setExpiresAt(record.expiresAt());
        repository.save(entity);
    }
}
