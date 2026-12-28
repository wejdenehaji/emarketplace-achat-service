package com.marketplace.achat.adapter.messaging;

import com.marketplace.achat.adapter.out.persistence.entity.OutboxEventJpaEntity;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataOutboxRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Transactional Outbox Relay Publisher.
 * Reads unpublished rows from OUTBOX_EVENT in occurrence order, publishes each message to Kafka
 * partitioned by aggregateId (orderId), and marks published_at only after broker acknowledgement.
 * On Kafka outage, leaves published_at NULL and increments retry_count so publication succeeds once Kafka recovers.
 */
@Component
public class OutboxRelayPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayPublisher.class);

    private final SpringDataOutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final int batchSize;
    private final int maxRetries;
    private final long sendTimeoutMs;
    private final boolean enabled;

    public OutboxRelayPublisher(
            SpringDataOutboxRepository outboxRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            TransactionTemplate transactionTemplate,
            Clock clock,
            @Value("${achat.outbox.batch-size:50}") int batchSize,
            @Value("${achat.outbox.max-retries:20}") int maxRetries,
            @Value("${achat.outbox.send-timeout-ms:5000}") long sendTimeoutMs,
            @Value("${achat.outbox.enabled:true}") boolean enabled
    ) {
        this.outboxRepository = outboxRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.batchSize = batchSize;
        this.maxRetries = maxRetries;
        this.sendTimeoutMs = sendTimeoutMs;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${achat.outbox.poll-interval-ms:2000}")
    public void scheduledRelay() {
        if (!enabled) {
            return;
        }
        publishPendingBatch();
    }

    /**
     * Publishes one batch of unpublished Outbox events. Callable directly in tests and admin operations.
     *
     * @return number of events successfully published to Kafka
     */
    public int publishPendingBatch() {
        List<OutboxEventJpaEntity> batch = outboxRepository
                .findByPublishedAtIsNullAndRetryCountLessThanOrderByOccurredAtAsc(maxRetries, PageRequest.of(0, batchSize));

        int published = 0;
        for (OutboxEventJpaEntity event : batch) {
            try {
                ProducerRecord<String, String> record = new ProducerRecord<>(
                        event.getTopic(),
                        event.getAggregateId().toString(),
                        event.getPayload()
                );
                record.headers().add(new RecordHeader("eventId", event.getEventId().toString().getBytes(StandardCharsets.UTF_8)));
                record.headers().add(new RecordHeader("eventType", event.getEventType().getBytes(StandardCharsets.UTF_8)));
                record.headers().add(new RecordHeader("correlationId", event.getCorrelationId().getBytes(StandardCharsets.UTF_8)));
                record.headers().add(new RecordHeader("schemaVersion", String.valueOf(event.getSchemaVersion()).getBytes(StandardCharsets.UTF_8)));

                kafkaTemplate.send(record).get(sendTimeoutMs, TimeUnit.MILLISECONDS);

                transactionTemplate.executeWithoutResult(status -> {
                    OutboxEventJpaEntity managed = outboxRepository.findById(event.getEventId()).orElse(null);
                    if (managed != null && managed.getPublishedAt() == null) {
                        managed.setPublishedAt(clock.instant());
                        managed.setLastError(null);
                        outboxRepository.save(managed);
                    }
                });
                published++;
            } catch (Exception ex) {
                log.warn("Outbox publication failed for eventId={} eventType={} (retryCount={}): {}",
                        event.getEventId(), event.getEventType(), event.getRetryCount() + 1, ex.getMessage());
                transactionTemplate.executeWithoutResult(status -> {
                    OutboxEventJpaEntity managed = outboxRepository.findById(event.getEventId()).orElse(null);
                    if (managed != null && managed.getPublishedAt() == null) {
                        managed.setRetryCount(managed.getRetryCount() + 1);
                        String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                        managed.setLastError(msg.length() > 990 ? msg.substring(0, 990) : msg);
                        outboxRepository.save(managed);
                    }
                });
            }
        }
        return published;
    }
}
