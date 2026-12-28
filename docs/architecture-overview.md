# E-Marketplace — Achat Microservice Architecture Overview

## 1. Scope & Bounded Context Ownership

The e-marketplace is decomposed into business subdomains aligned with Strategic Domain-Driven Design (DDD). **Achat** is the **orchestrator of the customer purchase journey** (shopping cart, guest & registered checkout, immutable order snapshots, Saga coordination, pre-fulfilment cancellation, and order lifecycle event publication).

### Subdomain Ownership Matrix

| Bounded Context | Authoritative Ownership | Relationship to Achat |
| --- | --- | --- |
| **Achat** (this service) | Shopping cart lifecycle, checkout orchestration, immutable order snapshots, order lifecycle state machine, cancellation boundary, Saga coordination, Transactional Outbox | Core purchase orchestrator |
| **Client** | Customer registration, credentials, profile, account lifecycle | Upstream identity; Achat stores only optional `customerId` (from verified JWT `sub`) and never duplicates the Client aggregate |
| **Article** | Product identity, catalogue metadata, descriptions, categories, active/discontinued status | Upstream (Open Host Service + ACL); Achat validates purchasability and snapshots receipt fields at checkout |
| **Inventory / Stock** | Available stock quantities, stock reservations, release, expiry, warehouse operations | Upstream/Supplier (Customer-Supplier + ACL); Achat requests reservations and stores only `reservationId` |
| **Vente** | Selling prices, commercial price quotes, discount calculations, offer validity windows | Upstream (OHS + ACL); Achat requests time-limited quotes and rejects expired quotes |
| **Comptabilité** | TVA/tax rules, tax rates, rounding policy, financial ledger postings | Upstream for tax calculation (OHS + ACL); downstream consumer of `OrderConfirmed` / `OrderCancelled` events |
| **Marketing** | Campaigns, targeting, eligibility, recommendations | Separate from checkout totals; Marketing defines campaigns while **Vente** remains the sole authority for final discount amounts |
| **Paiement** | Payment authorization, capture, void, refund, PSP/card vaulting | Peer integration (Customer-Supplier + ACL); raw PAN/CVV never enters Achat |
| **Livraison** | Fulfilment acceptance, picking/packing, shipment, carrier tracking | Downstream of `OrderConfirmed` / `OrderReadyForFulfilment`; upstream for `FulfilmentStarted` (the cancellation boundary) |
| **Statistique** | Analytics, sales indicators, reporting, post-delivery feedback | Downstream async Kafka consumer of Achat lifecycle events; never called synchronously during checkout |
| **Fournisseur** | Supplier contracts and procurement replenishment | Separate Ways from Achat (interacts with Inventory for replenishment, never customer orders) |

---

## 2. Ubiquitous Language Glossary

Every term below is reflected identically in diagrams, domain classes, REST DTOs, Kafka events, database tables, and automated tests:

| Term | Exact Meaning in Achat | Code Artifact |
| --- | --- | --- |
| **Cart / Panier** | Mutable temporary selection of products and positive quantities for a guest session or registered customer | `domain.cart.Cart` |
| **CartItem / LignePanier** | One product reference and requested quantity inside a `Cart` | `domain.cart.CartItem` |
| **Checkout / PasserCommande** | Idempotent Saga attempt converting an active non-empty `Cart` into a confirmed `Order` | `application.usecase.CheckoutSagaOrchestrator` |
| **BuyerSnapshot** | Immutable purchase-time buyer name, email, and phone snapshot | `domain.order.BuyerSnapshot` |
| **AddressSnapshot** | Immutable purchase-time delivery address snapshot | `domain.order.AddressSnapshot` |
| **Order / Commande** | Historical purchase aggregate root owning lifecycle state and commercial snapshots | `domain.order.Order` |
| **OrderLine / LigneCommande** | Immutable order-time snapshot of product, quantity, price, discount, and tax | `domain.order.OrderLine` |
| **Money / Montant** | Exact decimal amount (`BigDecimal`, scale 2, `HALF_UP`) plus ISO-4217 `Currency` | `domain.shared.Money` |
| **Quantity / Quantité** | Strictly positive bounded unit count (`1..1000`) | `domain.shared.Quantity` |
| **PriceSnapshot / DevisPrix** | Accepted time-limited commercial quote from Vente preserved immutably on the order | `domain.order.PriceSnapshot` |
| **TaxSnapshot / Instantané fiscal** | Applied TVA rate and tax amount supplied by Comptabilité | `domain.order.TaxSnapshot` |
| **StockReservation** | Inventory's temporary stock hold referenced only by `reservationId` and `StockReservationState` | `domain.order.StockReservationState` |
| **PaymentAuthorization** | Paiement approval allowing confirmation before capture; tracked via `paymentId` and `PaymentSettlementState` | `domain.order.PaymentSettlementState` |
| **FulfilmentStarted (`PROCESSING`)** | Event from Livraison marking that warehouse fulfilment started — **pre-fulfilment cancellation boundary** | `Order.recordFulfilmentStarted(...)` |
| **Saga** | Long-running checkout/cancellation workflow coordinated via short local ACID transactions and compensating actions | `CheckoutSagaOrchestrator`, `CancellationSagaOrchestrator` |
| **OutboxEvent** | Domain event serialized in `EventEnvelope` and committed in the same local DB transaction as the `Order` mutation | `OutboxEventJpaEntity`, `OutboxRelayPublisher` |

---

## 3. Hexagonal Architecture (Ports & Adapters)

```text
com.marketplace.achat
├── domain/                 # PURE JAVA 21 — ZERO Spring, JPA, Kafka, Jackson, or Validation imports
│   ├── shared/             # Money, Quantity, CustomerId, ProductId, DomainEvent, DomainExceptions
│   ├── cart/               # Cart (Aggregate Root), CartItem, CartStatus, CartId, CartItemId
│   └── order/              # Order (Aggregate Root), OrderLine, Snapshots, Coordination States, Domain Events
├── application/            # Use-case orchestration & port contracts
│   ├── port/in/            # ManageCartUseCase, SubmitCheckoutUseCase, QueryOrderUseCase, RequestCancellationUseCase, HandleSagaEventUseCase, ReconcileWorkflowsUseCase
│   ├── port/out/           # Persistence, Outbox, Inbox, Idempotency, Metrics, and 6 External Context Ports
│   ├── dto/                # Commands, Views, Outcomes, AuthenticatedBuyer
│   └── usecase/            # CartApplicationService, CheckoutSagaOrchestrator, CancellationSagaOrchestrator, OrderQueryService, SagaEventReactionService, WorkflowReconciliationService
├── adapter/
│   ├── in/web/             # REST Controllers, Validated DTOs, RFC 7807 GlobalExceptionHandler
│   ├── messaging/          # EventEnvelope, EventPayloads, OutboxRelayPublisher, AchatSagaKafkaConsumer
│   └── out/
│       ├── persistence/    # JPA Entities, Spring Data Repositories, Mappers, Optimistic Locking Adapters
│       ├── article/        # HttpArticleCatalogAdapter + SimulatedArticleCatalogStubAdapter
│       ├── vente/          # HttpVentePricingAdapter + SimulatedVentePricingStubAdapter
│       ├── comptabilite/   # HttpComptabiliteTaxAdapter + SimulatedComptabiliteTaxStubAdapter
│       ├── inventory/      # HttpInventoryReservationAdapter + SimulatedInventoryReservationStubAdapter
│       ├── paiement/       # HttpPaiementAdapter + SimulatedPaiementStubAdapter
│       └── livraison/      # HttpLivraisonFulfilmentAdapter + SimulatedLivraisonFulfilmentStubAdapter
└── configuration/          # Security, Rate Limiting, Correlation ID, Resilience4j, Kafka DLQ, AOP, Micrometer, OpenAPI
```

Dependency direction is strictly enforced by an automated unit test (`HexagonalArchitectureTest`):
- `domain` depends on **nothing** outside the Java 21 standard library.
- `application` depends only on `domain`.
- `adapter` implements ports and translates external protocols through Anticorruption Layers (ACL).
- Controllers never inject repositories or expose JPA entities.

---

## 4. Consistency, Saga & Reliability Model

1. **No Distributed JTA/XA Transactions**: Each bounded context owns its database and commits local ACID transactions independently. Two-phase commit across Inventory, Paiement, and Achat would create tight temporal coupling, distributed lock contention, and brittle availability.
2. **Short Local ACID Transactions per Saga Step**: `CheckoutSagaOrchestrator` and `CancellationSagaOrchestrator` use `TransactionTemplate` so database connections are never held open during external HTTP calls. If a timeout occurs on stock reservation or payment authorization, the durable `PENDING`/`STOCK_RESERVED` row remains committed for reconciliation.
3. **Stock Before Payment**: Achat reserves stock before authorizing payment to minimize financial reversals on out-of-stock products. If payment is rejected, Achat immediately executes compensating `releaseReservation`.
4. **Payment Timeout ≠ Failure**: A read timeout or 5xx on `POST /payment-authorizations` leaves `paymentSettlementState = AUTHORIZATION_PENDING` and returns `202 Accepted`. Achat NEVER assumes failure, NEVER releases stock prematurely, and NEVER blindly retries authorization. `WorkflowReconciliationService` first queries `GET /payment-authorizations/by-request/pay-auth-{orderId}` to discover the authoritative outcome without risking a duplicate charge.
5. **Transactional Outbox + Idempotent Inbox**:
   - Every committed `Order` transition writes its `EventEnvelope` JSON row to `OUTBOX_EVENT` inside the **same local database transaction**, eliminating the DB/Kafka dual-write gap.
   - `OutboxRelayPublisher` polls unpublished rows and stamps `published_at` only after Kafka broker acknowledgement. During a Kafka outage, rows stay durable and retry until the broker recovers.
   - `AchatSagaKafkaConsumer` checks and inserts `PROCESSED_EVENT(event_id)` in the same local transaction as the aggregate transition, deduplicating at-least-once deliveries. Poison messages retry twice and route to `achat.saga.responses.DLT`.
   - Achat honestly guarantees **at-least-once delivery + idempotent processing** (never falsely claiming end-to-end exactly-once business semantics).

---

## 5. Resilience, Protocol Choices, AOP & Scalability

### Resilience4j Policy
- **Timeouts**: Dedicated `RestClient` per external context with explicit connect (1.5s) and read (2s–4s) timeouts.
- **Circuit Breaker**: Sliding window of 10 calls, opens at 50% failure rate (minimum 5 calls), failing fast for 15s before half-open probes.
- **Bulkhead**: Max 20 concurrent calls per external context so one slow dependency cannot exhaust Tomcat worker threads.
- **Selective Retry**: Bounded retries (3 attempts, 200ms wait) applied **only** to safe read/calculation queries (`Article`, `Vente`, `Comptabilité`) — **never** on non-idempotent financial mutations (`authorizePayment`, `voidAuthorization`, `refundPayment`).

### Technology & Protocol Choices
- **REST + Kafka over GraphQL / gRPC / WebFlux**: Customer cart/order actions are straightforward CRUD + command endpoints with clear HTTP caching/status semantics (`201`, `202`, `409`), while downstream reactions are decoupled events on Kafka. GraphQL would add query complexity without a multi-graph aggregation need; gRPC adds protobuf/HTTP2 overhead without low-latency binary streaming needs; Spring MVC + JPA is simpler and more predictable than reactive WebFlux with blocking JDBC.
- **Spring Cloud Gateway vs NGINX**: Distinct responsibilities. In production, **NGINX** acts as the L4/L7 edge reverse proxy, TLS terminator, and load balancer, whereas **Spring Cloud Gateway** handles API-level cross-cutting routing, JWT/OAuth2 edge verification, and API rate policies. Neither is bundled unnecessarily into this single-microservice repo.
- **Spring AOP**: Strictly confined to `UseCaseObservabilityAspect` (structured timing and success/failure logging without logging sensitive payloads). Zero business rules live in aspects.

### Scale Cube Strategy
- **X-Axis (Horizontal Cloning)**: `achat-service` is stateless (no HTTP session state; guest tokens are validated against PostgreSQL hashes, JWTs are stateless HS256). Multiple replicas scale behind a load balancer.
- **Y-Axis (Functional Decomposition)**: Achieved through bounded-context microservices (`Achat`, `Article`, `Vente`, `Comptabilité`, `Inventory`, `Paiement`, `Livraison`, `Statistique`).
- **Z-Axis (Data Partitioning / Sharding)**: Deferred until measured database write/storage saturation warrants sharding (e.g., by `customer_id` or `order_id` hash). Kafka partitioning by `orderId` enables parallel consumer throughput per partition without introducing premature PostgreSQL sharding.

---

## 6. Security & Data Protection
- **Registered Identity**: `CustomerId` is extracted strictly from the verified JWT `sub` claim (`SecurityConfiguration` + `BuyerSecurityContextResolver`), never trusted from JSON request bodies.
- **Guest Access Security**: Guest checkout returns a 256-bit cryptographically random `guestAccessToken` **once**. Only its SHA-256 hex digest (`guest_token_hash`) and expiration (`guest_token_expires_at`) are persisted in `ORDERS`; verification uses constant-time `MessageDigest.isEqual`. Order UUIDs are never treated as secrets.
- **PCI-DSS Scope Avoidance**: Raw card numbers (13–19 digits) are actively rejected by `CheckoutSagaOrchestrator`; only tokenized references from `Paiement` are accepted.
- **Abuse Prevention**: `GuestEndpointRateLimitingFilter` enforces per-IP rate limits (`429 Too Many Requests`) on guest checkout and guest order lookup.
- **Privacy & Log Hygiene**: Structured logs include `correlationId`, `orderId`, `eventId`, `operation`, `result`, and `durationMs`, and never log `X-Guest-Access-Token`, `Authorization` headers, or buyer PII.
