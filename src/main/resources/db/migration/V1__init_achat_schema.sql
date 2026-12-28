-- Achat Bounded Context Schema (V1)
-- Portable PostgreSQL 16 / ANSI SQL (also compatible with H2 PostgreSQL mode for test verification).
-- No cross-service foreign keys: customer_id, product_id, reservation_id, payment_id, fulfilment_ref are external references.

CREATE TABLE cart (
    cart_id           UUID PRIMARY KEY,
    customer_id       UUID,
    guest_session_ref VARCHAR(128),
    status            VARCHAR(32) NOT NULL,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    version           BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE cart_item (
    cart_item_id UUID PRIMARY KEY,
    cart_id      UUID NOT NULL,
    product_id   VARCHAR(64) NOT NULL,
    quantity     INTEGER NOT NULL,
    CONSTRAINT fk_cart_item_cart FOREIGN KEY (cart_id) REFERENCES cart (cart_id) ON DELETE CASCADE
);

CREATE TABLE orders (
    order_id                  UUID PRIMARY KEY,
    cart_id                   UUID NOT NULL,
    customer_id               UUID,
    guest_token_hash          VARCHAR(64),
    guest_token_expires_at    TIMESTAMP WITH TIME ZONE,
    idempotency_key           VARCHAR(128) NOT NULL UNIQUE,
    correlation_id            VARCHAR(64) NOT NULL,
    buyer_name                VARCHAR(200) NOT NULL,
    buyer_email               VARCHAR(254) NOT NULL,
    buyer_phone               VARCHAR(40) NOT NULL,
    delivery_street           VARCHAR(255) NOT NULL,
    delivery_city             VARCHAR(120) NOT NULL,
    delivery_postal_code      VARCHAR(32) NOT NULL,
    delivery_country          VARCHAR(64) NOT NULL,
    delivery_address_snapshot VARCHAR(1000) NOT NULL,
    price_quote_id            VARCHAR(128) NOT NULL,
    tax_calculation_ref       VARCHAR(128) NOT NULL,
    status                    VARCHAR(40) NOT NULL,
    stock_reservation_state   VARCHAR(40) NOT NULL,
    payment_settlement_state  VARCHAR(40) NOT NULL,
    delivery_handoff_state    VARCHAR(40) NOT NULL,
    currency                  VARCHAR(3) NOT NULL,
    subtotal                  NUMERIC(19, 4) NOT NULL,
    discount_total            NUMERIC(19, 4) NOT NULL,
    tax_total                 NUMERIC(19, 4) NOT NULL,
    delivery_charge           NUMERIC(19, 4) NOT NULL,
    grand_total               NUMERIC(19, 4) NOT NULL,
    reservation_id            VARCHAR(128),
    payment_id                VARCHAR(128),
    fulfilment_ref            VARCHAR(128),
    failure_reason            VARCHAR(500),
    cancellation_reason       VARCHAR(500),
    created_at                TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at                TIMESTAMP WITH TIME ZONE NOT NULL,
    confirmed_at              TIMESTAMP WITH TIME ZONE,
    processing_started_at     TIMESTAMP WITH TIME ZONE,
    cancelled_at              TIMESTAMP WITH TIME ZONE,
    version                   BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE order_line (
    order_line_id                UUID PRIMARY KEY,
    order_id                     UUID NOT NULL,
    product_id                   VARCHAR(64) NOT NULL,
    product_name_snapshot        VARCHAR(255) NOT NULL,
    product_description_snapshot VARCHAR(1000) NOT NULL,
    quantity                     INTEGER NOT NULL,
    unit_price                   NUMERIC(19, 4) NOT NULL,
    discount_amount              NUMERIC(19, 4) NOT NULL,
    tax_rate_snapshot            NUMERIC(7, 4) NOT NULL,
    tax_amount                   NUMERIC(19, 4) NOT NULL,
    line_total                   NUMERIC(19, 4) NOT NULL,
    CONSTRAINT fk_order_line_order FOREIGN KEY (order_id) REFERENCES orders (order_id) ON DELETE CASCADE
);

CREATE TABLE outbox_event (
    event_id       UUID PRIMARY KEY,
    aggregate_id   UUID NOT NULL,
    event_type     VARCHAR(100) NOT NULL,
    topic          VARCHAR(120) NOT NULL,
    schema_version INTEGER NOT NULL,
    correlation_id VARCHAR(64) NOT NULL,
    causation_id   VARCHAR(128),
    payload        VARCHAR(16384) NOT NULL,
    occurred_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at   TIMESTAMP WITH TIME ZONE,
    retry_count    INTEGER NOT NULL DEFAULT 0,
    last_error     VARCHAR(1000)
);

CREATE TABLE processed_event (
    event_id      UUID PRIMARY KEY,
    consumer_name VARCHAR(100) NOT NULL,
    event_type    VARCHAR(100) NOT NULL,
    aggregate_id  VARCHAR(64),
    processed_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE idempotency_record (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    operation       VARCHAR(64) NOT NULL,
    request_hash    VARCHAR(64) NOT NULL,
    resource_id     UUID NOT NULL,
    http_status     INTEGER NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at      TIMESTAMP WITH TIME ZONE NOT NULL
);
