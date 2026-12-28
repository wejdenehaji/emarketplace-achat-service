package com.marketplace.achat.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.achat.adapter.messaging.EventEnvelope;
import com.marketplace.achat.adapter.messaging.EventPayloads;
import com.marketplace.achat.adapter.messaging.OutboxRelayPublisher;
import com.marketplace.achat.adapter.out.persistence.entity.OutboxEventJpaEntity;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataOutboxRepository;
import com.marketplace.achat.adapter.out.persistence.repository.SpringDataProcessedEventRepository;
import com.marketplace.achat.application.port.out.OrderRepositoryPort;
import com.marketplace.achat.application.port.out.OutboxPort;
import com.marketplace.achat.domain.cart.CartId;
import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.GuestAccessGrant;
import com.marketplace.achat.domain.order.Order;
import com.marketplace.achat.domain.order.OrderLine;
import com.marketplace.achat.domain.order.OrderStatus;
import com.marketplace.achat.domain.order.PriceSnapshot;
import com.marketplace.achat.domain.order.TaxSnapshot;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.ProductId;
import com.marketplace.achat.domain.shared.Quantity;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies real Kafka broker integration via @EmbeddedKafka (KRaft in-JVM broker):
 * - Scenario 10: Kafka unavailable after local commit -> Outbox retains event and publishes later upon recovery.
 * - Scenario 11: Duplicate inbound Kafka event -> deduplicated via PROCESSED_EVENT with zero duplicate transitions.
 * - Poison pill / invalid Kafka record -> bounded retries then routed to achat.saga.responses.DLT.
 */
@SpringBootTest
@ActiveProfiles("test")
@EmbeddedKafka(
        partitions = 1,
        topics = {"achat.orders.events", "achat.saga.responses", "achat.saga.responses.DLT"}
)
@TestPropertySource(properties = {
        "achat.kafka.consumer.auto-startup=true"
})
class OutboxAndKafkaIdempotencyIntegrationTest {

    @Autowired private EmbeddedKafkaBroker embeddedKafka;
    @Autowired private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired private OrderRepositoryPort orderRepository;
    @Autowired private OutboxPort outboxPort;
    @Autowired private SpringDataOutboxRepository outboxJpaRepository;
    @Autowired private SpringDataProcessedEventRepository processedEventRepository;
    @Autowired private OutboxRelayPublisher outboxRelayPublisher;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private Clock clock;

    @Test
    @SuppressWarnings("unchecked")
    void outboxRetainsEventDuringKafkaOutageAndPublishesWhenBrokerRecovers() throws Exception {
        Order order = createAndSaveConfirmedOrder();
        List<OutboxEventJpaEntity> before = outboxJpaRepository.findByAggregateIdOrderByOccurredAtAsc(order.id().value());
        assertThat(before).isNotEmpty();
        assertThat(before).allMatch(e -> e.getPublishedAt() == null);

        // Simulate Kafka outage using a failing KafkaTemplate on a relay instance
        KafkaTemplate<String, String> failingTemplate = mock(KafkaTemplate.class);
        CompletableFuture failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Simulated Kafka broker outage"));
        when(failingTemplate.send(any(org.apache.kafka.clients.producer.ProducerRecord.class)))
                .thenReturn(failedFuture);

        OutboxRelayPublisher outageRelay = new OutboxRelayPublisher(
                outboxJpaRepository, failingTemplate, transactionTemplate, clock, 50, 20, 2000, true
        );
        int publishedDuringOutage = outageRelay.publishPendingBatch();
        assertThat(publishedDuringOutage).isZero();

        List<OutboxEventJpaEntity> afterOutage = outboxJpaRepository.findByAggregateIdOrderByOccurredAtAsc(order.id().value());
        assertThat(afterOutage).allSatisfy(e -> {
            assertThat(e.getPublishedAt()).isNull();
            assertThat(e.getRetryCount()).isGreaterThanOrEqualTo(1);
            assertThat(e.getLastError()).contains("Simulated Kafka broker outage");
        });

        // Kafka recovers -> real OutboxRelayPublisher publishes to @EmbeddedKafka and stamps published_at!
        int publishedAfterRecovery = outboxRelayPublisher.publishPendingBatch();
        assertThat(publishedAfterRecovery).isGreaterThanOrEqualTo(before.size());

        List<OutboxEventJpaEntity> afterRecovery = outboxJpaRepository.findByAggregateIdOrderByOccurredAtAsc(order.id().value());
        assertThat(afterRecovery).allSatisfy(e -> assertThat(e.getPublishedAt()).isNotNull());

        // Verify the real Kafka topic received the OrderConfirmed envelope partitioned by orderId
        Map<String, Object> consumerProps = KafkaTestUtils.consumerProps("verify-outbox-" + UUID.randomUUID(), "true", embeddedKafka);
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(
                consumerProps, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            embeddedKafka.consumeFromAnEmbeddedTopic(consumer, "achat.orders.events");
            var records = KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(5));
            boolean foundConfirmed = false;
            for (ConsumerRecord<String, String> rec : records) {
                if (order.id().value().toString().equals(rec.key()) && rec.value().contains("\"OrderConfirmed\"")) {
                    foundConfirmed = true;
                    break;
                }
            }
            assertThat(foundConfirmed).isTrue();
        }
    }

    @Test
    void duplicateKafkaEventIsDeduplicatedViaProcessedEventInbox() throws Exception {
        Order order = createAndSaveConfirmedOrder();
        UUID eventId = UUID.randomUUID();
        EventEnvelope<EventPayloads.FulfilmentStartedPayload> envelope = new EventEnvelope<>(
                eventId,
                "FulfilmentStarted",
                1,
                Instant.now(),
                "livraison-service",
                order.id().value(),
                order.correlationId(),
                null,
                new EventPayloads.FulfilmentStartedPayload(order.id().value(), "SHIP-KAFKA-1")
        );
        String json = objectMapper.writeValueAsString(envelope);

        // Publish the EXACT SAME event twice
        kafkaTemplate.send("achat.saga.responses", order.id().value().toString(), json).get();
        kafkaTemplate.send("achat.saga.responses", order.id().value().toString(), json).get();

        // Wait until consumer processes the event
        long deadline = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < deadline) {
            if (processedEventRepository.existsById(eventId)) {
                break;
            }
            Thread.sleep(150);
        }
        // Allow second duplicate message time to be consumed and skipped
        Thread.sleep(500);

        assertThat(processedEventRepository.existsById(eventId)).isTrue();
        Order reloaded = orderRepository.findById(order.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(OrderStatus.PROCESSING);
        assertThat(reloaded.fulfilmentRef()).isEqualTo("SHIP-KAFKA-1");
        // Version only incremented ONCE (from 1 -> 2), proving duplicate did NOT re-execute transition
        assertThat(reloaded.version()).isEqualTo(2L);
    }

    @Test
    void malformedPoisonMessageIsRoutedToDeadLetterTopic() throws Exception {
        String poisonKey = "poison-" + UUID.randomUUID();
        kafkaTemplate.send("achat.saga.responses", poisonKey, "{invalid-json-payload").get();

        Map<String, Object> dltProps = KafkaTestUtils.consumerProps("verify-dlt-" + UUID.randomUUID(), "true", embeddedKafka);
        dltProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (Consumer<String, String> dltConsumer = new DefaultKafkaConsumerFactory<>(
                dltProps, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            embeddedKafka.consumeFromAnEmbeddedTopic(dltConsumer, "achat.saga.responses.DLT");
            ConsumerRecord<String, String> dltRecord = KafkaTestUtils.getSingleRecord(
                    dltConsumer, "achat.saga.responses.DLT", Duration.ofSeconds(10));
            assertThat(dltRecord.key()).isEqualTo(poisonKey);
            assertThat(dltRecord.value()).isEqualTo("{invalid-json-payload");
        }
    }

    private Order createAndSaveConfirmedOrder() {
        Instant now = Instant.now();
        OrderLine line = OrderLine.create(
                ProductId.of("PROD-MOUSE-002"), "Wireless Mouse", "Bluetooth",
                Quantity.of(1),
                new PriceSnapshot("Q-K", Money.of("50.00", "EUR"), Money.zero("EUR")),
                new TaxSnapshot("T-K", new BigDecimal("0.2000"), Money.of("10.00", "EUR"))
        );
        Order pending = Order.createPending(
                CartId.newId(), null, new GuestAccessGrant("b".repeat(64), now.plusSeconds(3600)),
                "idem-kafka-" + UUID.randomUUID(), "corr-kafka-" + UUID.randomUUID(),
                new BuyerSnapshot("Karim", "karim@example.com", "+21650111222"),
                new AddressSnapshot("10 Ave", "Tunis", "1000", "TN"),
                "Q-K", "T-K", List.of(line), Money.of("5.00", "EUR"), now
        );
        Order saved = orderRepository.save(pending);
        outboxPort.enqueueAll(pending.pullDomainEvents(), "init");

        saved.recordStockReserved("RES-K", now.plusSeconds(1));
        saved.recordPaymentAuthorized("PAY-K", now.plusSeconds(2));
        saved.confirm(now.plusSeconds(3));
        Order confirmed = orderRepository.save(saved);
        outboxPort.enqueueAll(saved.pullDomainEvents(), "confirm");
        return confirmed;
    }
}
