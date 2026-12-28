package com.marketplace.achat.configuration;

import com.marketplace.achat.application.port.out.MetricsPort;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Micrometer metrics adapter exposing all operational KPIs required by the specification:
 * checkout outcomes & latency, stock reservations, payment authorizations, cancellations,
 * Outbox backlog & age, pending Saga count & age, duplicate events, and DLQ counts.
 */
@Component
public class MicrometerAchatMetricsAdapter implements MetricsPort {

    private final MeterRegistry registry;

    public MicrometerAchatMetricsAdapter(
            MeterRegistry registry,
            OutboxPort outboxPort,
            OrderRepositoryPort orderRepository,
            Clock clock
    ) {
        this.registry = registry;

        Gauge.builder("achat.outbox.backlog.count", outboxPort, OutboxPort::countUnpublished)
                .description("Number of unpublished events waiting in OUTBOX_EVENT")
                .register(registry);

        Gauge.builder("achat.outbox.oldest.age.seconds", outboxPort, port ->
                        port.findOldestUnpublishedOccurredAt()
                                .map(ts -> (double) Math.max(0L, Duration.between(ts, clock.instant()).getSeconds()))
                                .orElse(0.0))
                .description("Age in seconds of the oldest unpublished Outbox event")
                .register(registry);

        Gauge.builder("achat.saga.pending.count", orderRepository, OrderRepositoryPort::countPendingSagaOrders)
                .description("Number of orders currently in pending/reconciliation Saga states")
                .register(registry);

        Gauge.builder("achat.saga.pending.oldest.age.seconds", orderRepository, repo ->
                        repo.findOldestPendingSagaUpdatedAt()
                                .map(ts -> (double) Math.max(0L, Duration.between(ts, clock.instant()).getSeconds()))
                                .orElse(0.0))
                .description("Age in seconds of the oldest pending Saga order")
                .register(registry);
    }

    @Override
    public void recordCheckoutOutcome(String outcome, Duration duration) {
        Counter.builder("achat.checkout.total")
                .tag("outcome", outcome)
                .register(registry)
                .increment();
        Timer.builder("achat.checkout.latency")
                .tag("outcome", outcome)
                .register(registry)
                .record(duration);
    }

    @Override
    public void recordStockReservation(String outcome) {
        Counter.builder("achat.stock.reservation.total")
                .tag("outcome", outcome)
                .register(registry)
                .increment();
    }

    @Override
    public void recordPaymentAuthorization(String outcome) {
        Counter.builder("achat.payment.authorization.total")
                .tag("outcome", outcome)
                .register(registry)
                .increment();
    }

    @Override
    public void recordCancellationOutcome(String outcome) {
        Counter.builder("achat.cancellation.total")
                .tag("outcome", outcome)
                .register(registry)
                .increment();
    }

    @Override
    public void recordDlqMessage(String topic) {
        Counter.builder("achat.kafka.dlq.total")
                .tag("topic", topic)
                .register(registry)
                .increment();
    }

    @Override
    public void recordDuplicateEventSkipped(String eventType) {
        Counter.builder("achat.kafka.duplicate_events.total")
                .tag("eventType", eventType)
                .register(registry)
                .increment();
    }
}
