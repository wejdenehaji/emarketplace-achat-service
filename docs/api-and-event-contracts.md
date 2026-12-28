# REST API, External Integration & Kafka Event Contracts — Achat Microservice

## 1. Customer & Operations REST API (`/api/v1`)

Interactive OpenAPI 3.1 / Swagger UI is served at:
- OpenAPI JSON: `GET /v3/api-docs`
- Swagger UI: `GET /swagger-ui.html`

### Endpoints Overview

| Method | Endpoint | Auth / Access | Status Codes | Purpose |
| --- | --- | --- | --- | --- |
| `POST` | `/api/v1/carts` | Optional JWT or anonymous guest | `201 Created` | Create a registered cart (`CustomerId` from JWT `sub`) or guest cart (returns `guestSessionRef`) |
| `GET` | `/api/v1/carts/{cartId}` | Owner JWT, `X-Guest-Session-Id`, or `ROLE_ADMIN` | `200`, `401`, `403`, `404` | Retrieve cart items with indicative totals from Vente |
| `POST` | `/api/v1/carts/{cartId}/items` | Owner JWT or `X-Guest-Session-Id` | `200`, `400`, `401`, `403`, `404`, `409` | Validate product via Article and add positive quantity (`1..1000`) |
| `PATCH` | `/api/v1/carts/{cartId}/items/{itemId}` | Owner JWT or `X-Guest-Session-Id` | `200`, `400`, `401`, `403`, `404`, `409` | Update cart item quantity |
| `DELETE` | `/api/v1/carts/{cartId}/items/{itemId}` | Owner JWT or `X-Guest-Session-Id` | `204`, `401`, `403`, `404`, `409` | Remove item from active cart |
| `POST` | `/api/v1/orders` | Owner JWT or `X-Guest-Session-Id` + required `Idempotency-Key` | `201`, `202`, `200` (replay), `400`, `401`, `403`, `409`, `429` | Submit guest or registered checkout Saga |
| `GET` | `/api/v1/orders/{orderId}` | Owner JWT, `X-Guest-Access-Token`, or `ROLE_ADMIN` | `200`, `401`, `403`, `404`, `429` | Retrieve full order snapshot & lifecycle status |
| `GET` | `/api/v1/orders?status=&page=0&size=20` | Registered `ROLE_CUSTOMER` (or `ROLE_ADMIN`) | `200`, `400`, `401`, `403` | Paginated order history for authenticated customer (max `size=50`) |
| `POST` | `/api/v1/orders/{orderId}/cancellation` | Owner JWT, `X-Guest-Access-Token`, or `ROLE_ADMIN` | `200`, `202`, `400`, `401`, `403`, `404`, `409` | Request cancellation (accepted only before `PROCESSING`) |
| `GET` | `/api/v1/admin/workflows/stuck` | `ROLE_ADMIN` | `200`, `401`, `403` | List orders awaiting reconciliation or delivery handoff retry |
| `POST` | `/api/v1/admin/workflows/reconcile` | `ROLE_ADMIN` | `200`, `401`, `403` | Trigger batch safe reconciliation of all stuck workflows |
| `POST` | `/api/v1/admin/workflows/{orderId}/reconcile` | `ROLE_ADMIN` | `200`, `401`, `403`, `404` | Reconcile one stuck workflow safely |
| `POST` | `/api/v1/dev/tokens` | Local/demo profiles only (`achat.security.dev-token-endpoint.enabled=true`) | `200` | Mint local HS256 JWT for Swagger/curl evaluation |

### Standard Request/Response Headers
- `Idempotency-Key` (required on `POST /api/v1/orders`, optional on cancellation): guarantees duplicate checkout submissions do not double-reserve or double-charge; reusing the same key with a different payload returns `409 Conflict`.
- `X-Correlation-Id` (optional inbound, always echoed outbound): propagated across SLF4J MDC, `Order`, `OutboxEvent`, Kafka headers, and outbound HTTP calls.
- `X-Guest-Session-Id`: binds a guest cart to its anonymous session.
- `X-Guest-Access-Token`: 256-bit cryptographically random expiring token returned **once** on guest checkout (`guestAccessToken`), hashed with SHA-256 at rest, required for guest order lookup and cancellation.
- `Authorization: Bearer <jwt>`: HS256 JWT with `sub` (`CustomerId` UUID) and `roles` (`["CUSTOMER"]` or `["ADMIN"]`).

### Error Format
All errors return RFC 7807 `application/problem+json` (`ProblemDetail`) with `status`, `title`, `detail`, `correlationId`, and optional `errorCode` / `fieldErrors`.

---

## 2. External Bounded Context Contracts (ACL Ports)

Every external integration has two replaceable implementations controlled by `achat.integrations.<context>.mode`:
- `http`: Real `RestClient` adapter with explicit connect/read timeouts, `X-Correlation-Id`, ACL DTO translation, and Resilience4j (`CircuitBreaker`, `Bulkhead`, selective `Retry`).
- `simulated` (default in standalone/local mode): Clearly named `Simulated*StubAdapter` logging `[SIMULATED-STUB]` on startup.

| External Context | Output Port | HTTP Contract (`mode=http`) | Simulated Stub (`mode=simulated`) |
| --- | --- | --- | --- |
| **Article** | `ArticleCatalogPort` | `GET /api/v1/products/{id}`, `POST /api/v1/products/batch-lookup` | `SimulatedArticleCatalogStubAdapter` |
| **Vente** | `VentePricingPort` | `POST /price-quotes` | `SimulatedVentePricingStubAdapter` |
| **Comptabilité** | `ComptabiliteTaxPort` | `POST /tax-calculations` | `SimulatedComptabiliteTaxStubAdapter` |
| **Inventory** | `InventoryReservationPort` | `POST /reservations`, `POST /reservations/{id}/release`, `GET /reservations/by-request/{requestId}` | `SimulatedInventoryReservationStubAdapter` |
| **Paiement** | `PaiementPort` | `POST /payment-authorizations`, `POST /payments/{id}/void`, `POST /payments/{id}/refund`, `GET /payment-authorizations/by-request/{requestId}` | `SimulatedPaiementStubAdapter` |
| **Livraison** | `LivraisonFulfilmentPort` | `POST /fulfilment-orders` | `SimulatedLivraisonFulfilmentStubAdapter` |

---

## 3. Apache Kafka Event Contracts

### Standard Event Envelope (`EventEnvelope<T>`)

Every published and consumed Kafka message uses the versioned JSON envelope below (partitioned by `aggregateId` = `orderId`):

```json
{
  "eventId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "eventType": "OrderConfirmed",
  "schemaVersion": 1,
  "occurredAt": "2026-12-26T22:35:00Z",
  "producer": "achat-service",
  "aggregateId": "9c2e8a1b-4c5d-4e6f-8a9b-0c1d2e3f4a5b",
  "correlationId": "corr-12345",
  "causationId": "PAY-SIM-1a2b3c4d",
  "payload": {}
}
```

### Events Published by Achat (Topic: `achat.orders.events`)

Published durably via the Transactional Outbox (`OUTBOX_EVENT` -> `OutboxRelayPublisher`), keyed by `orderId`:

| `eventType` | When Emitted | Key Payload Fields | Primary Consumers |
| --- | --- | --- | --- |
| `OrderSubmitted` | Local Tx1 when `PENDING` order is persisted | `aggregateId`, `customerId`, `grandTotal`, `currency`, `lineCount` | Statistique, audit |
| `OrderConfirmed` | Local Tx when both stock reservation and payment authorization succeed | `aggregateId`, `customerId`, `reservationId`, `paymentId`, `subtotal`, `discountTotal`, `taxTotal`, `deliveryCharge`, `grandTotal`, `currency` | Livraison, Comptabilité, Statistique |
| `OrderReadyForFulfilment` | Same local Tx as `OrderConfirmed` | `aggregateId`, `deliveryAddressSummary`, `lineCount` | Livraison |
| `OrderCancellationRequested` | When pre-processing cancellation moves order to `CANCELLATION_PENDING` | `aggregateId`, `reason`, `reservationId`, `paymentId`, `stockReleaseRequired`, `paymentVoidRequired`, `paymentRefundRequired` | Inventory, Paiement, Audit |
| `OrderCancelled` | ONLY after all required stock/payment compensations complete | `aggregateId`, `reason`, `reservationId`, `paymentId` | Comptabilité, Statistique, Livraison |
| `OrderCancellationRejected` | When cancellation is requested after `FulfilmentStarted` (`PROCESSING`+) | `aggregateId`, `currentStatus`, `reason` | Customer notifications, Audit |

### Events Consumed by Achat (Topic: `achat.saga.responses`, Group: `achat-service`, DLQ: `achat.saga.responses.DLT`)

Consumed idempotently via `AchatSagaKafkaConsumer` -> `SagaEventReactionService` (atomic `PROCESSED_EVENT` insert + `Order` transition). Poison/unrecoverable messages retry twice (250 ms backoff) and route to `achat.saga.responses.DLT`.

| `eventType` | Producer Context | Key Payload Fields | Effect on `Order` |
| --- | --- | --- | --- |
| `StockReserved` | Inventory | `orderId`, `reservationId` | `PENDING` -> `STOCK_RESERVED` |
| `StockReservationRejected` | Inventory | `orderId`, `reason` | `PENDING` -> `REJECTED` |
| `PaymentAuthorized` | Paiement | `orderId`, `paymentId` | `STOCK_RESERVED` -> `PAYMENT_AUTHORIZED` -> `CONFIRMED` + Outbox + delivery handoff |
| `PaymentRejected` | Paiement | `orderId`, `reason` | Triggers compensating Inventory `releaseReservation` -> `REJECTED` |
| `PaymentCaptured` | Paiement | `orderId`, `paymentId`, `amount`, `currency` | Records `PaymentSettlementState.CAPTURED` (switches future pre-processing cancellation from void to refund) |
| `PaymentVoided` | Paiement | `orderId`, `paymentId` | Marks `VOIDED`; completes `CANCELLATION_PENDING` -> `CANCELLED` if stock released |
| `RefundCompleted` | Paiement | `orderId`, `paymentId`, `amount`, `currency` | Marks `REFUNDED`; completes `CANCELLATION_PENDING` -> `CANCELLED` if stock released |
| `FulfilmentAccepted` | Livraison | `orderId`, `fulfilmentRef` | Marks `DeliveryHandoffState.ACCEPTED` (still cancellable) |
| `FulfilmentStarted` | Livraison | `orderId`, `fulfilmentRef` | `CONFIRMED` -> `PROCESSING` (**cancellation boundary permanently crossed**) |
