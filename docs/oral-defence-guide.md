# Master's Oral Defence Guide — Achat Microservice

This handbook maps every course concept directly to the implemented code and prepares rigorous answers to all 17 core professor defence questions.

---

## 1. Course Concept-to-Code Traceability Matrix

| Course Concept | Implementation in `achat-service` |
| --- | --- |
| **Domain / Subdomain / Bounded Context** | `docs/architecture-overview.md` + 6 separate output ports (`ArticleCatalogPort`, `VentePricingPort`, `ComptabiliteTaxPort`, `InventoryReservationPort`, `PaiementPort`, `LivraisonFulfilmentPort`) |
| **Ubiquitous Language** | Consistent terms (`Cart`, `CartItem`, `Order`, `OrderLine`, `Money`, `Quantity`, `BuyerSnapshot`, `TaxSnapshot`, `OrderConfirmed`, `FulfilmentStarted`) across domain, REST, Kafka, DB, and tests |
| **Model-Driven Design** | `domain.cart.Cart` and `domain.order.Order` enforce all 10 invariants directly in Java 21 without framework dependencies (verified by `HexagonalArchitectureTest`) |
| **Entity / Value Object** | Entities: `Cart`, `CartItem`, `Order`. Immutable Value Objects: `Money`, `Quantity`, `OrderLine`, `BuyerSnapshot`, `AddressSnapshot`, `PriceSnapshot`, `TaxSnapshot`, `GuestAccessGrant` |
| **Aggregate** | Separate `Cart` and `Order` roots with `@Version` optimistic locking (`JpaCartRepositoryAdapter`, `JpaOrderRepositoryAdapter`) |
| **Context Mapping** | Upstream OHS + ACL (`Http*Adapter`), Customer-Supplier (`Inventory`, `Paiement`), Published Language (`EventEnvelope`), zero Shared Kernel |
| **Hexagonal Architecture** | Pure `domain/` -> `application/port/{in,out}` -> `adapter/{in/web, messaging, out/*}` |
| **Saga Orchestration** | `CheckoutSagaOrchestrator`, `CancellationSagaOrchestrator`, `WorkflowReconciliationService`, `SagaEventReactionService` |
| **Transactional Outbox & Inbox** | `OUTBOX_EVENT` (`JpaOutboxAdapter`, `OutboxRelayPublisher`) + `PROCESSED_EVENT` (`JpaProcessedEventAdapter`) |
| **Kafka** | Partitioned by `orderId` (`achat.orders.events`), consumer group `achat-service`, bounded retry + `achat.saga.responses.DLT` (`KafkaConfiguration`) |
| **Resilience4j** | `ResilienceConfiguration` (CircuitBreaker, Bulkhead, selective Retry) + explicit HTTP connect/read timeouts (`IntegrationClientsConfiguration`) |
| **AOP** | `UseCaseObservabilityAspect` strictly limited to timing & structured logging (zero business logic, zero PII logged) |
| **REST vs GraphQL/gRPC & MVC vs WebFlux** | ADR-011 & ADR-013 |
| **API Gateway vs NGINX** | ADR-014 |
| **Scale Cube** | ADR-015 (stateless X-axis replicas + Y-axis bounded contexts; Z-axis deferred) |
| **No JTA/XA** | ADR-010 (local ACID transactions via `TransactionTemplate` + Saga compensations) |

---

## 2. Concise, High-Impact Answers to the 17 Defence Questions

### Q1. Why is Achat not responsible for stock, tax, payment, or delivery?
Because each represents an independent business capability with its own authoritative data, concurrency rules, and regulatory/operational lifecycle. Inventory handles warehouse concurrency and overselling prevention; Comptabilité owns evolving fiscal/TVA law; Paiement isolates PCI-DSS card vaulting and PSP protocols; Livraison owns carrier logistics. Giving Achat ownership would violate Single Responsibility and Bounded Context isolation, turning the marketplace into a distributed monolith. Achat only **orchestrates** the purchase journey and preserves immutable order-time snapshots.

### Q2. Why is guest checkout supported, and how is guest access secured?
Guest checkout reduces purchase friction (FR-05/FR-06) without creating fake shadow accounts in the Client context (`customerId = null`). Security never relies on the order UUID alone: checkout mints a 256-bit `SecureRandom` expiring `guestAccessToken`, returns it **once**, stores only its **SHA-256 hash** (`guest_token_hash`) and expiration in `ORDERS`, verifies lookups using constant-time `MessageDigest.isEqual`, and applies per-IP rate limiting (`GuestEndpointRateLimitingFilter` -> `429`).

### Q3. Why are Cart and Order separate aggregates?
A `Cart` is mutable, temporary, expires if abandoned, holds indicative prices, and has no financial commitment (`ACTIVE`, `CHECKED_OUT`, `EXPIRED`). An `Order` is an immutable commercial record with strict financial invariants and a long-running distributed Saga lifecycle (`PENDING` -> `CONFIRMED` -> `PROCESSING` -> `DELIVERED` / `CANCELLED`). Merging them would pollute financial history with abandoned baskets and couple casual browsing mutations to order locking.

### Q4. Why are order snapshots immutable?
Product names, prices, discounts, tax rates, and buyer addresses change after checkout. Snapshotting `BuyerSnapshot`, `AddressSnapshot`, `PriceSnapshot`, `TaxSnapshot`, and `OrderLine` inside `orders`/`order_line` guarantees legal receipts, customer history, and accounting reconciliation remain historically accurate forever without runtime coupling to upstream services.

### Q5. What makes Inventory upstream of Achat for stock information?
In Strategic DDD, upstream means owning the authoritative model and supplying facts/decisions downstream. Inventory owns physical stock levels and reservation leases; Achat depends on Inventory's reservation decision (`StockReserved` vs `StockReservationRejected`) and translates Inventory's HTTP/event contract through an Anticorruption Layer (`HttpInventoryReservationAdapter`).

### Q6. Why is the Saga orchestrated by Achat rather than choreographed?
Checkout involves a strict business sequence (Product -> Quote -> Tax -> Reserve Stock -> Authorize Payment -> Confirm -> Delivery Handoff) with asymmetric failure compensations and timeout reconciliation. Centralizing orchestration in `CheckoutSagaOrchestrator` makes the state machine explicit, auditable, easy to test, and gives operations a single place (`AdminWorkflowController` + `WorkflowReconciliationService`) to inspect and recover stuck workflows without tracing cyclic event chains.

### Q7. What happens when stock reservation succeeds but payment fails?
`CheckoutSagaOrchestrator` marks `paymentSettlementState = REJECTED` and `stockReservationState = RELEASE_PENDING`, immediately calls `InventoryReservationPort.releaseReservation(...)` as a compensating action, and marks the order `REJECTED` with `stockReservationState = RELEASED` once confirmed. If Inventory is temporarily unreachable during release, the order stays in `RELEASE_PENDING` so `WorkflowReconciliationService` completes the release idempotently — preventing permanent stock leaks.

### Q8. What happens when payment times out and its outcome is unknown?
A timeout is **never** treated as payment failure, because Paiement may have already authorized the card before the HTTP response dropped! Achat keeps the order in `STOCK_RESERVED` with `paymentSettlementState = AUTHORIZATION_PENDING`, does **not** release stock, does **not** blindly retry authorization, and returns `202 Accepted`. Later, either an async Kafka `PaymentAuthorized`/`PaymentRejected` event resolves it, or `WorkflowReconciliationService` queries `GET /payment-authorizations/by-request/pay-auth-{orderId}` to confirm or compensate with **zero risk of duplicate charge**.

### Q9. How does Outbox prevent the dual-write problem?
Updating PostgreSQL and sending a Kafka message are two separate systems that cannot share an atomic transaction. With the Transactional Outbox (`JpaOutboxAdapter`), Achat inserts the serialized `EventEnvelope` into `OUTBOX_EVENT` inside the **exact same PostgreSQL ACID transaction** as the `ORDERS` update. If the DB rolls back, no event exists; if the DB commits and Kafka is down, the row survives and `OutboxRelayPublisher` publishes it once Kafka recovers (verified by `OutboxAndKafkaIdempotencyIntegrationTest`).

### Q10. Why are Kafka consumers idempotent?
Kafka provides at-least-once delivery under consumer rebalances, retries, or network hiccups. `SagaEventReactionService` checks and inserts `eventId` into `PROCESSED_EVENT` inside the **same local DB transaction** as the `Order` state transition, reinforced by idempotent aggregate guards and `@Version` optimistic locking. Re-delivering the same `FulfilmentStarted` or `PaymentAuthorized` message produces zero duplicate side effects.

### Q11. Why is exactly-once business processing not assumed?
Kafka's transactional EOS applies only within Kafka-to-Kafka read-process-write loops, not across external PostgreSQL databases and HTTP payment/inventory APIs. Therefore, distributed microservices must design for **at-least-once delivery + idempotent processing** (idempotency keys, `PROCESSED_EVENT` inbox, deterministic outbound request IDs, and status reconciliation).

### Q12. Why not JTA/XA across microservices?
Two-phase commit (2PC/XA) holds locks across heterogeneous databases over the network, destroys availability when any participant slows down or partitions, violates microservice database independence, and is incompatible with modern HTTP/Kafka APIs and external PSPs. Local ACID transactions + Saga + Outbox achieve high availability and clear business failure semantics instead.

### Q13. Why REST instead of GraphQL or gRPC?
Customer-facing cart/order operations map naturally to resource-oriented REST endpoints with standard HTTP status codes (`201`, `202`, `409`, `429`), OpenAPI tooling, and stateless JWT/header auth. GraphQL would add schema/query-cost overhead without flexible multi-entity client-driven graph queries; gRPC adds protobuf/HTTP2 complexity without a measured high-throughput streaming RPC requirement.

### Q14. What is the difference between API Gateway and NGINX?
**NGINX** is an edge reverse proxy and L4/L7 load balancer (TLS termination, connection buffering, static routing across stateless instances). **Spring Cloud Gateway** is an application-level API Gateway (centralized microservice routing, JWT/OAuth2 validation filters, API rate-limiting policies, circuit breaking at the API boundary). They solve different layers and should never be added redundantly just for architectural decoration.

### Q15. What exact event crosses the cancellation boundary?
`FulfilmentStarted` published by the **Livraison** bounded context! Consuming `FulfilmentStarted` transitions `Order` from `CONFIRMED` to `PROCESSING` (`deliveryHandoffState = FULFILMENT_STARTED`, `processingStartedAt` recorded). Any cancellation request after that point is rejected with `409 Conflict`, preserves `OrderStatus = PROCESSING`, emits `OrderCancellationRejected`, and directs the customer to the separate post-shipment returns workflow.

### Q16. How does the Scale Cube apply to this architecture?
- **X-axis:** Stateless `achat-service` containers clone horizontally behind a load balancer (`@Version` prevents concurrent write corruption).
- **Y-axis:** Functional split into autonomous bounded-context services (`Achat`, `Inventory`, `Paiement`, `Livraison`, etc.).
- **Z-axis:** Deferred intentionally — PostgreSQL indexing and Kafka partitioning by `orderId` provide ample scalability without premature database sharding complexity.

### Q17. How do tests prove domain invariants and compensation behaviour?
Automated JUnit 5 tests prove every rule directly:
- `HexagonalArchitectureTest` verifies zero framework imports in `domain/`.
- `MoneyAndQuantityTest`, `CartDomainTest`, `OrderDomainTest` prove all 10 domain invariants and state-machine boundaries.
- `CheckoutAndCancellationSagaUnitTest` proves stock-before-payment, stock release on payment failure, timeout reconciliation without duplicate charge, and delivery outage retry.
- `PersistenceAndFlywayIntegrationTest` proves Flyway migrations, Hibernate `ddl-auto=validate`, snapshot persistence, and `@Version` optimistic locking.
- `ExternalHttpAdaptersContractAndResilienceTest` proves real HTTP ACL contracts, real socket read-timeouts, and Resilience4j circuit breaker tripping.
- `OutboxAndKafkaIdempotencyIntegrationTest` proves Outbox survival across Kafka outages, duplicate-event inbox deduplication, and DLQ routing on a real `@EmbeddedKafka` broker.
- `AchatEndToEndApiIntegrationTest` proves all 15 critical scenarios end-to-end over real HTTP including security isolation, idempotency replay/conflict, OpenAPI, and Actuator health.
