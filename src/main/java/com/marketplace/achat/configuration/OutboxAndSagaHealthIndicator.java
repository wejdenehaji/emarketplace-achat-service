package com.marketplace.achat.configuration;

import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

@Component("achatOutboxAndSaga")
public class OutboxAndSagaHealthIndicator implements HealthIndicator {

    private final OutboxPort outboxPort;
    private final OrderRepositoryPort orderRepository;
    private final Clock clock;

    public OutboxAndSagaHealthIndicator(OutboxPort outboxPort, OrderRepositoryPort orderRepository, Clock clock) {
        this.outboxPort = outboxPort;
        this.orderRepository = orderRepository;
        this.clock = clock;
    }

    @Override
    public Health health() {
        long unpublishedOutbox = outboxPort.countUnpublished();
        long oldestOutboxAgeSec = outboxPort.findOldestUnpublishedOccurredAt()
                .map(ts -> Math.max(0L, Duration.between(ts, clock.instant()).getSeconds()))
                .orElse(0L);
        long pendingSagas = orderRepository.countPendingSagaOrders();

        return Health.up()
                .withDetail("outboxBacklogCount", unpublishedOutbox)
                .withDetail("oldestOutboxAgeSeconds", oldestOutboxAgeSec)
                .withDetail("pendingSagaCount", pendingSagas)
                .build();
    }
}
