package com.marketplace.achat.adapter.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketplace.achat.application.port.in.HandleSagaEventUseCase;
import com.marketplace.achat.domain.order.OrderId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Inbound Kafka consumer for Saga responses from Inventory, Paiement, and Livraison.
 * Delegates to {@link HandleSagaEventUseCase} which enforces idempotency via PROCESSED_EVENT.
 * Unparseable or repeatedly failing records are routed to the configured DLQ topic by KafkaConfiguration.
 */
@Component
public class AchatSagaKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(AchatSagaKafkaConsumer.class);

    private final HandleSagaEventUseCase sagaEventUseCase;
    private final ObjectMapper objectMapper;

    public AchatSagaKafkaConsumer(HandleSagaEventUseCase sagaEventUseCase, ObjectMapper objectMapper) {
        this.sagaEventUseCase = sagaEventUseCase;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = "${achat.kafka.topics.saga-responses:achat.saga.responses}",
            groupId = "${spring.kafka.consumer.group-id:achat-service}",
            autoStartup = "${achat.kafka.consumer.auto-startup:true}"
    )
    public void onMessage(String rawMessage) {
        try {
            JsonNode root = objectMapper.readTree(rawMessage);
            UUID eventId = requireUuid(root, "eventId");
            String eventType = requireText(root, "eventType");
            String correlationId = root.path("correlationId").asText("");
            Instant occurredAt = root.hasNonNull("occurredAt")
                    ? Instant.parse(root.get("occurredAt").asText())
                    : Instant.now();
            JsonNode payload = root.get("payload");
            if (payload == null || payload.isNull()) {
                throw new IllegalArgumentException("Kafka EventEnvelope missing payload for eventId=" + eventId);
            }

            UUID aggregateId = root.hasNonNull("aggregateId")
                    ? UUID.fromString(root.get("aggregateId").asText())
                    : requireUuid(payload, "orderId");
            OrderId orderId = OrderId.of(aggregateId);

            MDC.put("correlationId", correlationId);
            MDC.put("orderId", orderId.value().toString());
            MDC.put("eventId", eventId.toString());

            log.info("Consuming Kafka event eventType={} eventId={} orderId={}", eventType, eventId, orderId.value());

            switch (eventType) {
                case "StockReserved" -> sagaEventUseCase.handleStockReserved(
                        eventId, orderId, requireText(payload, "reservationId"), correlationId, occurredAt);
                case "StockReservationRejected" -> sagaEventUseCase.handleStockReservationRejected(
                        eventId, orderId, payload.path("reason").asText("Stock unavailable"), correlationId, occurredAt);
                case "PaymentAuthorized" -> sagaEventUseCase.handlePaymentAuthorized(
                        eventId, orderId, requireText(payload, "paymentId"), correlationId, occurredAt);
                case "PaymentRejected" -> sagaEventUseCase.handlePaymentRejected(
                        eventId, orderId, payload.path("reason").asText("Payment declined"), correlationId, occurredAt);
                case "PaymentCaptured" -> sagaEventUseCase.handlePaymentCaptured(
                        eventId, orderId, requireText(payload, "paymentId"), correlationId, occurredAt);
                case "PaymentVoided" -> sagaEventUseCase.handlePaymentVoided(
                        eventId, orderId, payload.path("paymentId").asText(""), correlationId, occurredAt);
                case "RefundCompleted" -> sagaEventUseCase.handleRefundCompleted(
                        eventId, orderId, payload.path("paymentId").asText(""), correlationId, occurredAt);
                case "FulfilmentAccepted" -> sagaEventUseCase.handleFulfilmentAccepted(
                        eventId, orderId, requireText(payload, "fulfilmentRef"), correlationId, occurredAt);
                case "FulfilmentStarted" -> sagaEventUseCase.handleFulfilmentStarted(
                        eventId, orderId, payload.path("fulfilmentRef").asText(""), correlationId, occurredAt);
                default -> throw new IllegalArgumentException("Unsupported Kafka eventType: " + eventType);
            }
        } catch (Exception ex) {
            log.error("Failed processing Kafka message (will trigger bounded retry / DLQ): {}", ex.getMessage());
            throw new IllegalStateException("Kafka message processing failed: " + ex.getMessage(), ex);
        } finally {
            MDC.remove("correlationId");
            MDC.remove("orderId");
            MDC.remove("eventId");
        }
    }

    private UUID requireUuid(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull() || child.asText().isBlank()) {
            throw new IllegalArgumentException("Missing required UUID field: " + field);
        }
        return UUID.fromString(child.asText().trim());
    }

    private String requireText(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull() || child.asText().isBlank()) {
            throw new IllegalArgumentException("Missing required text field: " + field);
        }
        return child.asText().trim();
    }
}
