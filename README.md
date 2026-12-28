# E-Marketplace — Achat Microservice (`achat-service`)

Authoritative Java 21 / Spring Boot 3.4 implementation of the **Achat** bounded context for the e-marketplace distributed system, built with **Domain-Driven Design (DDD)**, **Hexagonal Architecture**, **Saga Orchestration**, **Transactional Outbox**, **Idempotent Kafka Consumers**, **Resilience4j**, **Flyway**, and **Spring Security**.

---

## Architecture Highlights

- **Pure Domain Layer (`com.marketplace.achat.domain`)**: Zero Spring, JPA, Kafka, Jackson, or Bean Validation imports (enforced by `HexagonalArchitectureTest`).
- **Separate Aggregates**: `Cart` (`ACTIVE`, `CHECKED_OUT`, `EXPIRED`) and `Order` (`PENDING`, `STOCK_RESERVED`, `PAYMENT_AUTHORIZED`, `CONFIRMED`, `PROCESSING`, `SHIPPED`, `DELIVERED`, `CANCELLATION_PENDING`, `CANCELLED`, `REJECTED`) with `@Version` optimistic locking.
- **Immutable Purchase Snapshots**: Product details, Vente price quotes, discounts, Comptabilité TVA rates/amounts, buyer contact info, and delivery address are snapshotted immutably at checkout.
- **Guest & Registered Checkout**: Registered `CustomerId` is sourced strictly from verified HS256 JWT `sub`; guest checkout generates a one-time 256-bit `guestAccessToken` persisted only as a SHA-256 hash (`guest_token_hash`), protected by constant-time comparison and per-IP rate limiting.
- **Checkout & Cancellation Sagas**: Short local ACID transactions (`TransactionTemplate`) per step; stock reserved before payment; payment rejection releases stock; **payment timeout leaves order pending for deterministic status reconciliation (never assumed failed, never blindly retried)**; Livraison `FulfilmentStarted` locks the pre-fulfilment cancellation boundary (`409 Conflict` + `OrderCancellationRejected`).
- **Reliable Messaging**: Atomic PostgreSQL `OUTBOX_EVENT` relay (`OutboxRelayPublisher`) to `achat.orders.events` (partitioned by `orderId`) and idempotent `PROCESSED_EVENT` consumer (`AchatSagaKafkaConsumer`) on `achat.saga.responses` with bounded retry + `achat.saga.responses.DLT`.

---

## Documentation & Academic Defence Materials

- [Architecture Overview & Design Rationale](docs/architecture-overview.md)
- [All 12 UML, Context Map, State Machine & Sequence Diagrams (Mermaid)](docs/diagrams.md)
- [All 15 Architecture Decision Records (ADR-001 – ADR-015)](docs/adrs.md)
- [REST API, ACL Integration & Kafka Event Contracts](docs/api-and-event-contracts.md)
- [Master's Oral Defence Guide & 17 Professor Q&As](docs/oral-defence-guide.md)

---

## Prerequisites

- **Java 21+** (compiled with `--release 21`; verified on JDK 23.0.2)
- **Apache Maven 3.9+**
- **Docker & Docker Compose** (for running PostgreSQL 16 + Apache Kafka 3.8 KRaft + containerized `achat-service`, and for running the optional `@Testcontainers` suite)

---

## Running the Application

### Option 1 — Full Stack via Docker Compose (PostgreSQL 16 + Kafka 3.8 + Achat Service)

```bash
cp .env.example .env
docker compose up --build
```

Verify health and OpenAPI documentation:
- Health: `http://localhost:8080/actuator/health`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`
- Prometheus Metrics: `http://localhost:8080/actuator/prometheus`

### Option 2 — Local Zero-Docker Demo Mode (H2 PostgreSQL-Compatibility Mode + Simulated Stubs)

If PostgreSQL and Kafka are not running locally, start the service immediately using the `local-h2` profile (Flyway V1+V2 migrations and Hibernate `ddl-auto=validate` still execute!):

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local-h2
```

### Option 3 — Local Against Local PostgreSQL & Kafka (`local` profile)

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

---

## Running Tests & Packaging

### Run the Full Automated Test Suite

```bash
mvn clean test
```

> **Note on Windows JDK selection:** If `JAVA_HOME` is unset and Oracle's `javapath` defaults to an older JDK, point `JAVA_HOME` to Java 21+ (e.g., `$env:JAVA_HOME = "C:\Program Files\Java\jdk-23"; $env:PATH = "C:\Program Files\Java\jdk-23\bin;$env:PATH"; mvn clean test`).

- Unit, hexagonal architecture, persistence/Flyway, HTTP ACL/Resilience4j contract, `@EmbeddedKafka` Outbox/Inbox/DLQ, and end-to-end REST/Security tests **all run with zero external services required**.
- `PostgresKafkaTestcontainersIntegrationTest` uses `@Testcontainers(disabledWithoutDocker = true)`: it executes automatically against live PostgreSQL 16 + Apache Kafka containers when Docker Desktop is running, and skips cleanly when Docker is stopped.

### Build Executable Fat JAR

```bash
mvn clean package -DskipTests
```

---

## Quick Walkthrough (`curl` Demo)

### 1. Guest Checkout Flow

```bash
# 1. Create guest cart (copy cartId and guestSessionRef from response)
curl -s -X POST http://localhost:8080/api/v1/carts

# 2. Add a product (simulated catalog includes PROD-LAPTOP-001, PROD-MOUSE-002, PROD-BOOK-003)
curl -s -X POST http://localhost:8080/api/v1/carts/<CART_ID>/items \
  -H "Content-Type: application/json" \
  -H "X-Guest-Session-Id: <GUEST_SESSION_REF>" \
  -d '{"productId":"PROD-LAPTOP-001","quantity":1}'

# 3. Submit guest checkout (copy orderId and one-time guestAccessToken)
curl -s -X POST http://localhost:8080/api/v1/orders \
  -H "Content-Type: application/json" \
  -H "X-Guest-Session-Id: <GUEST_SESSION_REF>" \
  -H "Idempotency-Key: demo-guest-001" \
  -d '{
    "cartId":"<CART_ID>",
    "buyer":{"fullName":"Amine Ben Ali","email":"amine@example.com","phone":"+21620123456"},
    "deliveryAddress":{"street":"12 Ave Habib Bourguiba","city":"Tunis","postalCode":"1001","country":"TN"},
    "paymentMethodToken":"pm_tok_valid_demo",
    "promotionCode":"WELCOME10"
  }'

# 4. Retrieve guest order securely using X-Guest-Access-Token
curl -s http://localhost:8080/api/v1/orders/<ORDER_ID> \
  -H "X-Guest-Access-Token: <GUEST_ACCESS_TOKEN>"

# 5. Cancel order before Livraison FulfilmentStarted
curl -s -X POST http://localhost:8080/api/v1/orders/<ORDER_ID>/cancellation \
  -H "Content-Type: application/json" \
  -H "X-Guest-Access-Token: <GUEST_ACCESS_TOKEN>" \
  -d '{"reason":"Ordered wrong configuration"}'
```

### 2. Mint a Local Demo JWT (Registered Customer / Admin — Local Profiles Only)

```bash
curl -s -X POST http://localhost:8080/api/v1/dev/tokens \
  -H "Content-Type: application/json" \
  -d '{"roles":["CUSTOMER","ADMIN"]}'
```

---

## Simulated External Integrations (Transparency Notice)

Because external marketplace microservices (`Article`, `Vente`, `Comptabilité`, `Inventory`, `Paiement`, `Livraison`) are developed by other teams and not deployed in this repository, **all 6 external integrations default to clearly labeled local stub adapters** (`achat.integrations.<context>.mode=simulated`):

| Context | Simulated Stub Adapter (`mode=simulated`) | Real HTTP ACL Adapter (`mode=http`) |
| --- | --- | --- |
| Article | `SimulatedArticleCatalogStubAdapter` | `HttpArticleCatalogAdapter` |
| Vente | `SimulatedVentePricingStubAdapter` | `HttpVentePricingAdapter` |
| Comptabilité | `SimulatedComptabiliteTaxStubAdapter` | `HttpComptabiliteTaxAdapter` |
| Inventory | `SimulatedInventoryReservationStubAdapter` | `HttpInventoryReservationAdapter` |
| Paiement | `SimulatedPaiementStubAdapter` | `HttpPaiementAdapter` |
| Livraison | `SimulatedLivraisonFulfilmentStubAdapter` | `HttpLivraisonFulfilmentAdapter` |

No stub pretends to be a live external microservice; every stub logs `[SIMULATED-STUB]` on startup. Switching any integration to a live HTTP microservice requires only setting `INTEGRATION_<CONTEXT>_MODE=http` and `<CONTEXT>_SERVICE_URL=...` in `.env`. All 6 real HTTP ACL adapters, including timeouts and Resilience4j circuit breaking, are verified by `ExternalHttpAdaptersContractAndResilienceTest`.

### Deterministic Demo Triggers in Simulated Stubs
- Product `PROD-DISCONTINUED-999`: discontinued product rejection.
- Product `PROD-EXPIRED-QUOTE-408`: expired quote rejection.
- Product `PROD-OUT-OF-STOCK-404`: stock reservation rejection (payment never called).
- Payment token `pm_tok_reject`: payment rejection (triggers stock release compensation).
- Payment token `pm_tok_timeout`: payment timeout (`202 Accepted` pending; admin reconciliation confirms without duplicate charge).

---

## Known Limitations & Production Hardening Backlog

1. **External Services Simulated by Default**: Live inter-service testing requires deploying peer teams' `Article`, `Vente`, `Comptabilité`, `Inventory`, `Paiement`, and `Livraison` services and flipping `INTEGRATION_*_MODE=http`.
2. **JWT Key Distribution**: Uses symmetric HS256 (`JWT_SECRET`) + a local-only `/api/v1/dev/tokens` helper; production should switch `SecurityConfiguration` to asymmetric RS256/JWKS (`issuer-uri` / `jwk-set-uri`) issued by the Client/Identity Provider and keep `ACHAT_DEV_TOKEN_ENABLED=false`.
3. **Guest Token Delivery Channel**: Guest access tokens are returned once in the checkout response; production should additionally dispatch the link via an asynchronous verified email/SMS Notification service.
4. **Rate Limiting Storage**: `GuestEndpointRateLimitingFilter` uses in-memory per-instance Resilience4j buckets; multi-replica X-axis deployments should move rate limiting to Redis or Spring Cloud Gateway / NGINX edge.
5. **Post-Delivery Returns & Refunds**: Returns after `PROCESSING`/`SHIPPED`/`DELIVERED` are intentionally outside Achat's pre-fulfilment cancellation boundary.
