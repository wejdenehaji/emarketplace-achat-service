# E-Marketplace — Achat Architecture & UML Diagrams

All 12 diagrams below directly reflect the implemented codebase, REST endpoints, Kafka topics, JPA tables, and Saga orchestration logic.

---

## 1. Domain / Subdomain Ownership Diagram

```mermaid
flowchart TB
    subgraph Core["Core Purchase Orchestration"]
        ACHAT["Achat Service<br/>(Cart, Checkout Saga, Order Snapshots,<br/>Lifecycle, Cancellation, Outbox)"]
    end

    subgraph Upstream["Upstream Truth & Calculation Providers"]
        CLIENT["Client<br/>(Registered Identity & Profile)"]
        ARTICLE["Article<br/>(Product Catalogue & Status)"]
        VENTE["Vente<br/>(Price Quotes & Discounts)"]
        INVENTORY["Inventory / Stock<br/>(Stock Qty & Reservations)"]
        COMPTA["Comptabilite<br/>(TVA Rules & Accounting Ledger)"]
        MARKETING["Marketing<br/>(Campaign Strategy & Eligibility)"]
    end

    subgraph Peer["Financial Peer"]
        PAIEMENT["Paiement<br/>(Auth, Capture, Void, Refund)"]
    end

    subgraph Downstream["Downstream Consumers & Fulfilment"]
        LIVRAISON["Livraison<br/>(Fulfilment, Shipments, Tracking)"]
        STATS["Statistique<br/>(Analytics & Reporting)"]
    end

    subgraph Supply["Supply Side (Separate Ways)"]
        FOURN["Fournisseur<br/>(Supplier Procurement)"]
    end

    CLIENT -->|"Optional customerId (JWT sub)"| ACHAT
    ARTICLE -->|"Product validation & receipt snapshot"| ACHAT
    VENTE -->|"Time-limited price quote"| ACHAT
    MARKETING -.->|"Campaign rules to Vente"| VENTE
    INVENTORY -->|"Stock reservation / release"| ACHAT
    COMPTA -->|"Tax calculation snapshot"| ACHAT
    ACHAT <-->|"Auth / Void / Refund / Status"| PAIEMENT
    ACHAT -->|"Confirmed order handoff + Kafka events"| LIVRAISON
    LIVRAISON -->|"FulfilmentStarted (Cancellation Boundary)"| ACHAT
    ACHAT -->|"OrderConfirmed / OrderCancelled (Kafka)"| STATS
    ACHAT -->|"OrderConfirmed / OrderCancelled (Kafka)"| COMPTA
    FOURN -->|"Replenishment"| INVENTORY
```

---

## 2. Context Map (Upstream / Downstream & Integration Patterns)

```mermaid
flowchart LR
    ARTICLE["Article<br/>[Upstream / OHS]"] -->|"ACL (HttpArticleCatalogAdapter)"| ACHAT["Achat<br/>[Downstream / Orchestrator]"]
    VENTE["Vente<br/>[Upstream / OHS]"] -->|"ACL (HttpVentePricingAdapter)"| ACHAT
    COMPTA["Comptabilite<br/>[Upstream / OHS]"] -->|"ACL (HttpComptabiliteTaxAdapter)"| ACHAT
    INV["Inventory<br/>[Customer-Supplier]"] <-->|"ACL + Kafka Published Language"| ACHAT
    PAY["Paiement<br/>[Peer / Customer-Supplier]"] <-->|"ACL + Kafka Published Language"| ACHAT
    ACHAT -->|"Published Language (achat.orders.events)"| LIV["Livraison<br/>[Downstream / Upstream for ProcessingStarted]"]
    LIV -->|"Published Language (achat.saga.responses)"| ACHAT
    ACHAT -->|"Published Language (achat.orders.events)"| STAT["Statistique<br/>[Downstream]"]
    ACHAT -->|"Published Language (achat.orders.events)"| COMPTA
```

---

## 3. Use-Case Diagram

```mermaid
flowchart LR
    GUEST(["Guest Buyer"])
    REG(["Registered Customer"])
    ADMIN(["Operations / Admin"])
    EXT(["External Contexts<br/>Inventory / Paiement / Livraison"])

    subgraph AchatSystem["Achat Microservice (/api/v1)"]
        UC1["Create & Manage Cart<br/>(Add, Update, Remove, View)"]
        UC2["Submit Guest Checkout"]
        UC3["Submit Registered Checkout"]
        UC4["View Single Order<br/>(JWT or X-Guest-Access-Token)"]
        UC5["List Order History<br/>(Paginated)"]
        UC6["Request Pre-Fulfilment Cancellation"]
        UC7["Consume Saga Events<br/>(Kafka Idempotent Inbox)"]
        UC8["Inspect & Reconcile Stuck Workflows"]
    end

    GUEST --> UC1
    GUEST --> UC2
    GUEST --> UC4
    GUEST --> UC6

    REG --> UC1
    REG --> UC3
    REG --> UC4
    REG --> UC5
    REG --> UC6

    ADMIN --> UC4
    ADMIN --> UC8

    EXT --> UC7
```

---

## 4. Tactical DDD Class & Aggregate Diagram

```mermaid
classDiagram
    class Cart {
        <<Aggregate Root>>
        -CartId id
        -CustomerId customerId
        -String guestSessionRef
        -CartStatus status
        -Instant expiresAt
        -long version
        +addItem(ProductId, Quantity, boolean, Instant)
        +updateItemQuantity(CartItemId, Quantity, Instant)
        +removeItem(CartItemId, Instant)
        +ensureReadyForCheckout(Instant)
        +markCheckedOut(Instant)
        +expireIfDue(Instant)
    }

    class CartItem {
        <<Entity>>
        -CartItemId id
        -ProductId productId
        -Quantity quantity
    }

    class Order {
        <<Aggregate Root>>
        -OrderId id
        -CartId cartId
        -CustomerId customerId
        -GuestAccessGrant guestAccessGrant
        -String idempotencyKey
        -String correlationId
        -OrderStatus status
        -StockReservationState stockReservationState
        -PaymentSettlementState paymentSettlementState
        -DeliveryHandoffState deliveryHandoffState
        -Money subtotal
        -Money discountTotal
        -Money taxTotal
        -Money deliveryCharge
        -Money grandTotal
        -String reservationId
        -String paymentId
        -String fulfilmentRef
        -long version
        +recordStockReserved(String, Instant)
        +recordStockReservationRejected(String, Instant)
        +recordPaymentAuthorized(String, Instant)
        +recordPaymentRejected(String, Instant)
        +confirm(Instant)
        +recordFulfilmentStarted(String, Instant)
        +requestCancellation(String, Instant) boolean
        +recordStockReleased(Instant)
        +recordPaymentVoided(Instant)
        +recordRefundCompleted(Instant)
    }

    class OrderLine {
        <<Value Object Snapshot>>
        +OrderLineId id
        +ProductId productId
        +String productNameSnapshot
        +Quantity quantity
        +Money unitPrice
        +Money discountAmount
        +BigDecimal taxRateSnapshot
        +Money taxAmount
        +Money lineTotal
    }

    class BuyerSnapshot {
        <<Value Object>>
        +String fullName
        +String email
        +String phone
    }

    class AddressSnapshot {
        <<Value Object>>
        +String street
        +String city
        +String postalCode
        +String country
    }

    class Money {
        <<Value Object>>
        +BigDecimal amount
        +Currency currency
    }

    class Quantity {
        <<Value Object>>
        +int value
    }

    Cart "1" *-- "0..*" CartItem : owns
    Order "1" *-- "1..*" OrderLine : immutable snapshot
    Order "1" *-- "1" BuyerSnapshot : immutable
    Order "1" *-- "1" AddressSnapshot : immutable
    OrderLine --> Money
    OrderLine --> Quantity
    CartItem --> Quantity
```

---

## 5. Order State Machine & Cancellation Boundary

```mermaid
stateDiagram-v2
    [*] --> PENDING : createPending() + OrderSubmitted

    PENDING --> REJECTED : StockReservationRejected
    PENDING --> STOCK_RESERVED : StockReserved
    PENDING --> CANCELLATION_PENDING : requestCancellation()

    STOCK_RESERVED --> PAYMENT_AUTHORIZED : PaymentAuthorized
    STOCK_RESERVED --> REJECTED : PaymentRejected + StockReleased
    STOCK_RESERVED --> CANCELLATION_PENDING : requestCancellation()

    PAYMENT_AUTHORIZED --> CONFIRMED : confirm() + OrderConfirmed + OrderReadyForFulfilment
    PAYMENT_AUTHORIZED --> CANCELLATION_PENDING : requestCancellation()

    CONFIRMED --> PROCESSING : FulfilmentStarted (CANCELLATION BOUNDARY CROSSED)
    CONFIRMED --> CANCELLATION_PENDING : requestCancellation() before ProcessingStarted

    PROCESSING --> SHIPPED : recordShipped()
    SHIPPED --> DELIVERED : recordDelivered()

    PROCESSING --> PROCESSING : requestCancellation() -> REJECTED (409 + OrderCancellationRejected)
    SHIPPED --> SHIPPED : requestCancellation() -> REJECTED (409)
    DELIVERED --> DELIVERED : requestCancellation() -> REJECTED (409)

    CANCELLATION_PENDING --> CANCELLED : StockReleased AND (PaymentVoided OR RefundCompleted) -> OrderCancelled

    REJECTED --> [*]
    CANCELLED --> [*]
    DELIVERED --> [*]
```

---

## 6. Successful Checkout Sequence

```mermaid
sequenceDiagram
    actor Buyer
    participant Achat as Achat (CheckoutSagaOrchestrator)
    participant DB as PostgreSQL (Achat DB)
    participant Article as Article Adapter
    participant Vente as Vente Adapter
    participant Compta as Comptabilite Adapter
    participant Inv as Inventory Adapter
    participant Pay as Paiement Adapter
    participant Liv as Livraison Adapter

    Buyer->>Achat: POST /api/v1/orders (Idempotency-Key)
    Achat->>DB: Check IdempotencyRecord & load Cart
    Achat->>Article: Validate active & purchasable products
    Article-->>Achat: ProductCatalogInfo snapshot
    Achat->>Vente: POST /price-quotes
    Vente-->>Achat: PriceQuoteResult (valid expiresAt)
    Achat->>Compta: POST /tax-calculations
    Compta-->>Achat: TaxCalculationResult
    Achat->>DB: Tx1: Save PENDING Order + Cart CHECKED_OUT + Idempotency + Outbox(OrderSubmitted)
    Achat->>Inv: POST /reservations (requestId=res-{orderId})
    Inv-->>Achat: RESERVED (reservationId)
    Achat->>DB: Tx2: Update Order -> STOCK_RESERVED
    Achat->>Pay: POST /payment-authorizations (idempotencyKey=pay-auth-{orderId})
    Pay-->>Achat: AUTHORIZED (paymentId)
    Achat->>DB: Tx3: Update Order -> CONFIRMED + Outbox(OrderConfirmed, OrderReadyForFulfilment)
    Achat->>Liv: POST /fulfilment-orders (requestId=ship-{orderId})
    Liv-->>Achat: ACCEPTED (fulfilmentRef)
    Achat->>DB: Tx4: Record DeliveryHandoffState=ACCEPTED
    Achat-->>Buyer: 201 Created (OrderResponse + one-time guestAccessToken if guest)
```

---

## 7. Stock Rejection Sequence (Payment Never Authorized)

```mermaid
sequenceDiagram
    actor Buyer
    participant Achat as CheckoutSagaOrchestrator
    participant DB as PostgreSQL
    participant Inv as Inventory Adapter
    participant Pay as Paiement Adapter

    Buyer->>Achat: POST /api/v1/orders
    Achat->>DB: Tx1: Save PENDING Order + Outbox(OrderSubmitted)
    Achat->>Inv: POST /reservations (requestId=res-{orderId})
    Inv-->>Achat: REJECTED (INSUFFICIENT_STOCK)
    Achat->>DB: Tx2: Update Order -> REJECTED (stockReservationState=REJECTED)
    Note over Achat,Pay: Paiement is NEVER invoked when stock is unavailable
    Achat-->>Buyer: 409 Conflict (Order status=REJECTED)
```

---

## 8. Payment Failure & Stock Release Compensation Sequence

```mermaid
sequenceDiagram
    actor Buyer
    participant Achat as CheckoutSagaOrchestrator
    participant DB as PostgreSQL
    participant Inv as Inventory Adapter
    participant Pay as Paiement Adapter

    Buyer->>Achat: POST /api/v1/orders
    Achat->>DB: Tx1: Save PENDING Order
    Achat->>Inv: POST /reservations
    Inv-->>Achat: RESERVED (reservationId)
    Achat->>DB: Tx2: Update Order -> STOCK_RESERVED
    Achat->>Pay: POST /payment-authorizations
    Pay-->>Achat: REJECTED (CARD_DECLINED)
    Achat->>DB: Tx3: Mark paymentSettlementState=REJECTED, stockReservationState=RELEASE_PENDING
    Achat->>Inv: POST /reservations/{reservationId}/release (Compensation)
    Inv-->>Achat: RELEASED
    Achat->>DB: Tx4: Mark stockReservationState=RELEASED, Order status=REJECTED
    Achat-->>Buyer: 409 Conflict (Order status=REJECTED, stock released)
```

---

## 9. Payment Timeout & Status Reconciliation Sequence

```mermaid
sequenceDiagram
    actor Buyer
    actor Admin as Admin / Scheduled Reconciler
    participant Achat as Achat Service
    participant DB as PostgreSQL
    participant Pay as Paiement Adapter
    participant Liv as Livraison Adapter

    Buyer->>Achat: POST /api/v1/orders
    Note over Achat: Stock already RESERVED
    Achat->>Pay: POST /payment-authorizations (requestId=pay-auth-{orderId})
    Pay--xAchat: SocketTimeoutException (outcome UNKNOWN)
    Achat->>DB: Mark paymentSettlementState=AUTHORIZATION_PENDING (keep STOCK_RESERVED)
    Note over Achat: NEVER assume failure! NEVER release stock! NEVER blindly retry!
    Achat-->>Buyer: 202 Accepted (asynchronousPending=true)

    Admin->>Achat: POST /api/v1/admin/workflows/{orderId}/reconcile
    Achat->>Pay: GET /payment-authorizations/by-request/pay-auth-{orderId}
    Pay-->>Achat: AUTHORIZED (paymentId)
    Achat->>DB: Confirm Order + Outbox(OrderConfirmed, OrderReadyForFulfilment)
    Achat->>Liv: POST /fulfilment-orders
    Liv-->>Achat: ACCEPTED
    Achat-->>Admin: 200 OK (CONFIRMED without duplicate charge)
```

---

## 10. Cancellation Sequence (Before vs After ProcessingStarted)

```mermaid
sequenceDiagram
    actor Buyer
    participant Achat as CancellationSagaOrchestrator
    participant DB as PostgreSQL
    participant Inv as Inventory Adapter
    participant Pay as Paiement Adapter

    rect rgb(235, 248, 235)
        Note over Buyer,Pay: Case A: Order is CONFIRMED (before FulfilmentStarted)
        Buyer->>Achat: POST /api/v1/orders/{id}/cancellation
        Achat->>DB: Tx1: CANCELLATION_PENDING + Outbox(OrderCancellationRequested)
        Achat->>Inv: POST /reservations/{resId}/release
        Inv-->>Achat: RELEASED
        Achat->>DB: Tx2: stockReservationState=RELEASED
        alt Payment Authorized (not captured)
            Achat->>Pay: POST /payments/{payId}/void
            Pay-->>Achat: VOIDED
        else Payment Already Captured
            Achat->>Pay: POST /payments/{payId}/refund
            Pay-->>Achat: REFUNDED
        end
        Achat->>DB: Tx3: status=CANCELLED + Outbox(OrderCancelled)
        Achat-->>Buyer: 200 OK (CANCELLED)
    end

    rect rgb(252, 235, 235)
        Note over Buyer,Pay: Case B: Livraison already emitted FulfilmentStarted (PROCESSING)
        Buyer->>Achat: POST /api/v1/orders/{id}/cancellation
        Achat->>DB: Keep status=PROCESSING + Outbox(OrderCancellationRejected)
        Achat-->>Buyer: 409 Conflict (REJECTED_PAST_BOUNDARY)
    end
```

---

## 11. Transactional Outbox & Idempotent Kafka Consumer Sequence

```mermaid
sequenceDiagram
    participant Service as Achat Use Case
    participant DB as PostgreSQL (Achat DB)
    participant Relay as OutboxRelayPublisher
    participant Kafka as Apache Kafka
    participant Consumer as AchatSagaKafkaConsumer

    Service->>DB: Single ACID Tx: Update ORDERS + Insert OUTBOX_EVENT
    DB-->>Service: Commit OK

    loop Scheduled Poll (every 2s)
        Relay->>DB: SELECT unpublished OUTBOX_EVENT ORDER BY occurred_at
        Relay->>Kafka: Send EventEnvelope (key=orderId, topic=achat.orders.events)
        alt Broker Available
            Kafka-->>Relay: Ack
            Relay->>DB: UPDATE published_at = NOW()
        else Broker Outage
            Kafka--xRelay: Timeout / Error
            Relay->>DB: UPDATE retry_count = retry_count + 1 (stays unpublished)
        end
    end

    Kafka->>Consumer: Deliver EventEnvelope (achat.saga.responses)
    Consumer->>DB: Single ACID Tx: Check PROCESSED_EVENT(eventId)
    alt New Event
        Consumer->>DB: Apply Order transition + Insert PROCESSED_EVENT + Insert OUTBOX_EVENT
        DB-->>Consumer: Commit OK
    else Duplicate Delivery
        Note over Consumer: Skip state transition & increment duplicate metric
    end
```

---

## 12. Deployment Diagram

```mermaid
flowchart TB
    CLIENT["Web / Mobile Clients"]
    EDGE["Optional Edge Layer<br/>(NGINX Reverse Proxy / TLS<br/>+ Spring Cloud Gateway)"]

    subgraph AchatCluster["Achat Stateless Replicas (Scale Cube X-Axis)"]
        A1["achat-service #1<br/>(Spring Boot 3.4 / Java 21)"]
        A2["achat-service #2<br/>(Spring Boot 3.4 / Java 21)"]
    end

    subgraph Infra["Dedicated Achat Infrastructure"]
        PG[("PostgreSQL 16<br/>achat_db<br/>Flyway Managed")]
        KAFKA[["Apache Kafka 3.8 (KRaft)<br/>achat.orders.events<br/>achat.saga.responses (+ .DLT)"]]
    end

    subgraph External["External Contexts (HTTP ACL or Local Simulated Stubs)"]
        EXT["Article | Vente | Comptabilite<br/>Inventory | Paiement | Livraison"]
    end

    CLIENT --> EDGE
    EDGE --> A1
    EDGE --> A2
    A1 --> PG
    A2 --> PG
    A1 <--> KAFKA
    A2 <--> KAFKA
    A1 -.->|"RestClient + Resilience4j (http mode)<br/>or Simulated*StubAdapter (local mode)"| EXT
    A2 -.-> EXT
```
