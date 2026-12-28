# Architecture Decision Records (ADRs) — Achat Microservice

This document records all 15 foundational architectural decisions governing the `achat-service` implementation.

---

## ADR-001: DDD Bounded Contexts and Service Ownership
- **Context:** The e-marketplace spans 10+ business subdomains (Client, Article, Achat, Vente, Fournisseur, Comptabilité, Marketing, Paiement, Livraison, Statistique, plus Inventory/Stock). Mixing responsibilities into one service creates a distributed monolith and conflicting rules.
- **Decision:** Achat owns exclusively the customer purchase journey (Cart, Checkout orchestration, Order snapshots, Order lifecycle, pre-fulfilment Cancellation, and Outbox events). Each external capability remains owned by its respective bounded context.
- **Rationale:** Aligns team autonomy, data ownership, and domain vocabulary around clear business invariants.
- **Alternatives Considered:** (1) Monolithic order-stock-payment service — rejected due to tight coupling and violated course DDD boundaries; (2) Shared database across teams — rejected because schema changes break independent deployment.
- **Consequences:** Requires explicit ports, ACL adapters, and asynchronous integration contracts.
- **Revisit Conditions:** Revisit only if organizational structure permanently merges two subdomains into a single team and lifecycle.

## ADR-002: Guest Checkout Without Mandatory Client Account
- **Context:** Forcing account registration increases checkout abandonment; however, guest orders still require buyer contact/delivery details and secure post-checkout lookup/cancellation.
- **Decision:** Allow guest checkout with `customerId = null`, mandatory `BuyerSnapshot` (fullName, email, phone) + `AddressSnapshot`, and a cryptographically random 256-bit expiring `guestAccessToken` returned once and stored solely as a SHA-256 hash (`GuestAccessGrant`).
- **Rationale:** Supports frictionless conversion without polluting the Client context with fake shadow accounts, while avoiding insecure lookup by guessable order IDs.
- **Alternatives Considered:** (1) Mandatory registration — rejected by FR-05/FR-06; (2) Creating shadow Client accounts — rejected as cross-context pollution; (3) Accessing guest orders by UUID alone — rejected as insufficient authorization.
- **Consequences:** Requires `X-Guest-Session-Id` (cart), `X-Guest-Access-Token` (order), constant-time hash comparison, and guest endpoint rate limiting (`GuestEndpointRateLimitingFilter`).
- **Revisit Conditions:** If legal/marketplace rules later mandate KYC for all buyers.

## ADR-003: Separate Cart and Order Aggregates
- **Context:** A cart is mutable, short-lived, may expire abandoned, and carries only indicative prices. An order is an immutable historical legal/commercial commitment with a Saga lifecycle.
- **Decision:** Model `Cart` (`domain.cart`) and `Order` (`domain.order`) as two completely separate aggregates with distinct statuses (`CartStatus` vs `OrderStatus`) and tables (`cart`/`cart_item` vs `orders`/`order_line`).
- **Rationale:** Prevents checkout invariants from blocking casual browsing and prevents cart edits from mutating committed purchase records.
- **Alternatives Considered:** Modelling a cart as an `Order` in `DRAFT` status — rejected because draft orders pollute financial/order queries, mix optimistic locks, and violate aggregate cohesion.
- **Consequences:** Checkout explicitly transitions `Cart` to `CHECKED_OUT` and constructs a fresh `Order` aggregate with a new `OrderId`.
- **Revisit Conditions:** None anticipated; separation is a core e-commerce invariant.

## ADR-004: Immutable Order Snapshots
- **Context:** Product names, selling prices, promotions, tax rates, and buyer addresses change over time after an order is placed.
- **Decision:** Persist immutable snapshots (`BuyerSnapshot`, `AddressSnapshot`, `OrderLine` with `productNameSnapshot`, `unitPrice`, `discountAmount`, `taxRateSnapshot`, `taxAmount`, `lineTotal`) at checkout. `OrderPersistenceMapper.updateMutableFields` never updates snapshot columns.
- **Rationale:** Guarantees historical receipts, accounting reconciliation, and legal auditability remain accurate forever even if upstream catalogues or customer profiles change.
- **Alternatives Considered:** Live joins or runtime REST lookups to Article/Vente/Client when displaying past orders — rejected due to historical drift and availability coupling.
- **Consequences:** Controlled data duplication of purchase-time facts inside `orders` and `order_line`.
- **Revisit Conditions:** Only if privacy/GDPR erasure requires anonymizing `buyer_*` PII after statutory accounting retention expires.

## ADR-005: Inventory Owns Stock and Reservations
- **Context:** Multiple buyers can contend for the last unit in stock concurrently across marketplace channels.
- **Decision:** Achat never stores authoritative stock counts or edits stock tables. Achat requests short-lived reservations via `InventoryReservationPort` (`POST /reservations`), stores only `reservationId` and `StockReservationState`, and releases via `POST /reservations/{id}/release` on failure/cancellation.
- **Rationale:** Preserves a single authoritative writer for stock concurrency control.
- **Alternatives Considered:** Caching/decrementing stock inside Achat — rejected due to overselling races and violated bounded-context ownership.
- **Consequences:** Checkout must handle stock rejection (`409`), reservation timeouts (reconciled via `GET /reservations/by-request/{requestId}`), and release compensation.
- **Revisit Conditions:** If Inventory is packaged inside Article or Fournisseur by another team, keep the same port/ACL contract and simply point `INVENTORY_SERVICE_URL` to that service.

## ADR-006: Vente Owns Price & Discount Application; Marketing Owns Campaign Strategy
- **Context:** Both Marketing and Vente relate to promotions; allowing both to compute order totals creates inconsistent prices.
- **Decision:** Achat calls `VentePricingPort` (`POST /price-quotes`) passing optional `promotionCode` and rejects expired quotes (`!quote.isValidAt(now)`). Vente is the sole pricing/discount authority.
- **Rationale:** Single source of truth for commercial pricing and quote expiry validation.
- **Alternatives Considered:** Applying percentage discounts locally in Achat — rejected because discount stacking rules belong to Vente.
- **Consequences:** Checkout depends on fresh quotes; cart views explicitly label Vente amounts as indicative.
- **Revisit Conditions:** None.

## ADR-007: Comptabilité Owns Tax Policy; Achat Stores Tax Snapshot
- **Context:** TVA rates depend on jurisdiction, product tax category, and statutory rounding rules that evolve with legislation.
- **Decision:** Achat calls `ComptabiliteTaxPort` (`POST /tax-calculations`) during checkout and stores the returned `taxCalculationRef`, line `taxRateSnapshot`, and `taxAmount` immutably.
- **Rationale:** Keeps fiscal compliance in Comptabilité while preserving explainable receipts in Achat.
- **Alternatives Considered:** Hardcoding 20% VAT inside `Order` — rejected as a bounded-context violation.
- **Consequences:** Checkout requires a valid tax calculation before creating `PENDING` order; Comptabilité consumes `OrderConfirmed`/`OrderCancelled` asynchronously for ledger posting.
- **Revisit Conditions:** If high-latency external tax engines require local versioned tax-table caching published by Comptabilité as an optimization, Comptabilité still remains the rule owner.

## ADR-008: Achat Orchestrates the Checkout Saga
- **Context:** Checkout spans Product validation, Pricing, Tax, Stock reservation, Payment authorization, Order confirmation, and Delivery handoff, with explicit failure compensations.
- **Decision:** Implement **Saga Orchestration** inside Achat (`CheckoutSagaOrchestrator`, `CancellationSagaOrchestrator`, `WorkflowReconciliationService`) with explicit coordination states (`StockReservationState`, `PaymentSettlementState`, `DeliveryHandoffState`) and deterministic outbound request IDs.
- **Rationale:** Centralizes the complex purchase state machine, makes stock-before-payment ordering explicit, enables admin inspection/reconciliation of stuck workflows (FR-19), and avoids cyclic event choreography.
- **Alternatives Considered:** Pure event choreography — rejected because tracing multi-step failure compensations, timeouts, and cancellation races becomes opaque across 6 services.
- **Consequences:** Achat holds coordination logic while remaining strictly decoupled from external internal rules via ports/ACL.
- **Revisit Conditions:** If checkout evolves into a highly dynamic multi-seller split-shipment workflow, consider dedicated workflow engines while preserving Achat as domain owner.

## ADR-009: Transactional Outbox + Idempotent Kafka Consumers
- **Context:** Updating PostgreSQL and publishing to Kafka are two distinct systems; crashing between them causes lost events or phantom events (the dual-write problem). Kafka also guarantees at-least-once delivery.
- **Decision:** Persist serialized `EventEnvelope` rows in `OUTBOX_EVENT` inside the same local DB transaction as `Order` updates (`JpaOutboxAdapter`), relay them asynchronously via `OutboxRelayPublisher`, and deduplicate inbound Saga events atomically via `PROCESSED_EVENT` (`SagaEventReactionService`) with bounded retry + `.DLT` dead-letter queue.
- **Rationale:** Guarantees no committed order lifecycle event is silently lost even during Kafka outages, and duplicate broker deliveries never cause duplicate transitions.
- **Alternatives Considered:** (1) Best-effort `kafkaTemplate.send()` inside `@Transactional` — rejected due to dual-write loss; (2) Claiming Kafka EOS covers DB+HTTP business effects — rejected as technically false.
- **Consequences:** Slight asynchronous publication lag (2s poll interval) and need for outbox backlog monitoring (`achat.outbox.backlog.count`).
- **Revisit Conditions:** At very high throughput, replace polling relay with Debezium CDC reading PostgreSQL WAL from the exact same `OUTBOX_EVENT` table.

## ADR-010: Local ACID Transactions Only — No Cross-Service JTA/XA
- **Context:** Distributed checkout updates state across Achat, Inventory, Paiement, and Livraison.
- **Decision:** Reject JTA/XA two-phase commit across microservices. Use local ACID transactions per step (`TransactionTemplate`) plus Saga compensations and reconciliation.
- **Rationale:** XA requires locking resources across independent databases/HTTP services, degrades availability under network partitions, and is unsupported by external payment gateways and Kafka-to-DB workflows.
- **Alternatives Considered:** JTA/Atomikos distributed transaction coordinator — rejected as an anti-pattern in microservice architectures.
- **Consequences:** Eventual consistency across contexts; intermediate states (`PENDING`, `STOCK_RESERVED`, `CANCELLATION_PENDING`) are explicitly modelled in the domain.
- **Revisit Conditions:** None for distributed microservices.

## ADR-011: REST for Customer API, Kafka for Asynchronous Integration
- **Context:** Customers expect immediate HTTP feedback on cart edits and checkout initiation, while downstream consumers (Statistique, Comptabilité, Livraison) and asynchronous Saga responses benefit from durable decoupling.
- **Decision:** Expose versioned REST endpoints (`/api/v1/**`) documented via OpenAPI, use `RestClient` with timeouts for synchronous pre-checkout queries and command initiation, and use Apache Kafka (`achat.orders.events`, `achat.saga.responses`) partitioned by `orderId` for lifecycle facts and async Saga outcomes.
- **Rationale:** Matches each communication pattern to its operational requirement without forcing Kafka onto synchronous UI reads or HTTP polling onto analytics.
- **Alternatives Considered:** (1) Pure synchronous HTTP chain to Statistique & Comptabilité — rejected due to cascading failures; (2) Pure Kafka for cart CRUD — rejected due to poor UX.
- **Consequences:** Requires maintaining both OpenAPI schemas and versioned `EventEnvelope` schemas (`schemaVersion = 1`).
- **Revisit Conditions:** Revisit schema governance (e.g., Avro/Schema Registry) when multiple external teams integrate live.

## ADR-012: Cancellation Blocked After Fulfilment Processing Begins
- **Context:** Once warehouse staff begin picking/packing (`FulfilmentStarted`), simply cancelling the order without physical return logistics causes shipped-but-unpaid goods.
- **Decision:** When Livraison emits `FulfilmentStarted`, Achat transitions `Order` from `CONFIRMED` to `PROCESSING` (`deliveryHandoffState = FULFILMENT_STARTED`). Subsequent cancellation requests keep `OrderStatus = PROCESSING`, emit `OrderCancellationRejected` via Outbox, and return `409 Conflict` directing the buyer to the separate returns/refunds workflow. Before `PROCESSING`, cancellation transitions to `CANCELLATION_PENDING`, releases stock, voids authorization (or refunds if already `CAPTURED`), and marks `CANCELLED` + emits `OrderCancelled` only after all compensations complete.
- **Rationale:** Enforces an unambiguous physical/business boundary and guarantees financial consistency for both authorized and captured payments.
- **Alternatives Considered:** Allowing cancellation until `DELIVERED` — rejected as physically inconsistent with carrier dispatch.
- **Consequences:** Captures the exact payment capture milestone (`AUTHORIZED` -> void vs `CAPTURED` -> refund).
- **Revisit Conditions:** If Livraison adds a carrier-intercept SLA prior to `SHIPPED`, introduce an explicit intercept workflow rather than weakening the `PROCESSING` boundary.

## ADR-013: Spring MVC Over WebFlux; No GraphQL or gRPC Without Use Case
- **Context:** Technology hype often tempts teams to adopt WebFlux, GraphQL, or gRPC unnecessarily.
- **Decision:** Standardize on Spring MVC (`spring-boot-starter-web`) with Spring Data JPA (blocking JDBC) and JSON REST DTOs. Reject WebFlux, GraphQL, and gRPC.
- **Rationale:** JPA/Hibernate is inherently blocking; combining WebFlux with JDBC adds complexity without non-blocking end-to-end gain. REST JSON meets all customer API requirements cleanly.
- **Alternatives Considered:** Spring WebFlux + R2DBC, GraphQL, gRPC — rejected for adding unnecessary complexity without demonstrated requirements.
- **Consequences:** Simple debugging, straightforward Spring Security & MDC correlation propagation, and low onboarding friction.
- **Revisit Conditions:** Revisit gRPC only if ultra-low-latency high-volume internal binary RPC is measured as a bottleneck; revisit Java 21 Virtual Threads (`spring.threads.virtual.enabled=true`) before WebFlux if thread concurrency scales up.

## ADR-014: Spring Cloud Gateway and Optional NGINX Have Distinct Roles
- **Context:** Edge architecture discussions frequently conflate reverse proxies with API gateways.
- **Decision:** Keep `achat-service` deployable behind **NGINX** (edge TLS termination, L7 load balancing, static buffering) and/or **Spring Cloud Gateway** (application-aware API routing, centralized JWT/rate-limit filters), without embedding either needlessly into the service codebase.
- **Rationale:** Preserves separation of infrastructure edge concerns from the Achat bounded context and avoids "technology theatre".
- **Alternatives Considered:** Adding both NGINX and Spring Cloud Gateway containers into local `docker-compose.yml` for a single microservice — rejected as unnecessary decoration.
- **Consequences:** `achat-service` remains self-contained while exposing `/actuator/health/readiness` and honoring `X-Forwarded-For` / `X-Correlation-Id` when fronted by a gateway or proxy.
- **Revisit Conditions:** Add Spring Cloud Gateway when multiple marketplace microservices are deployed together in a unified cluster.

## ADR-015: Scale Cube X/Y First; Z-Axis Only When Measured
- **Context:** Premature database sharding complicates queries, migrations, and transactions without real load justification.
- **Decision:** Design for **X-axis** horizontal stateless scaling (multiple `achat-service` replicas with optimistic locking `@Version` and stateless JWT/hashed guest tokens) and **Y-axis** functional microservice decomposition first. Defer **Z-axis** PostgreSQL sharding until measured load justifies it.
- **Rationale:** X/Y scaling plus proper PostgreSQL indexing (`customer_id + created_at`, `status + created_at`, `published_at + occurred_at`) and Kafka `orderId` partitioning handles substantial load cleanly.
- **Alternatives Considered:** Immediate Citus/Vitess sharding — rejected as premature complexity.
- **Consequences:** Straightforward Flyway migrations, ACID Outbox commits, and clean operational recovery.
- **Revisit Conditions:** Introduce Z-axis partitioning (e.g., PostgreSQL declarative table partitioning by `created_at` or hash sharding by `order_id`) when table size or write IOPS exceeds single-primary PostgreSQL vertical limits.
