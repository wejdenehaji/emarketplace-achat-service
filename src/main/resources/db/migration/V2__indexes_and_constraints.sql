-- Indexes and Integrity Constraints (V2)

ALTER TABLE cart_item
    ADD CONSTRAINT uk_cart_item_cart_product UNIQUE (cart_id, product_id);

ALTER TABLE cart_item
    ADD CONSTRAINT chk_cart_item_quantity_positive CHECK (quantity > 0);

ALTER TABLE order_line
    ADD CONSTRAINT chk_order_line_quantity_positive CHECK (quantity > 0);

ALTER TABLE orders
    ADD CONSTRAINT chk_orders_amounts_non_negative CHECK (
        subtotal >= 0 AND discount_total >= 0 AND tax_total >= 0 AND delivery_charge >= 0 AND grand_total >= 0
    );

CREATE INDEX idx_cart_customer_status ON cart (customer_id, status);
CREATE INDEX idx_cart_expires_status ON cart (status, expires_at);

CREATE INDEX idx_orders_customer_created ON orders (customer_id, created_at DESC);
CREATE INDEX idx_orders_status_created ON orders (status, created_at ASC);
CREATE INDEX idx_orders_reservation_id ON orders (reservation_id);
CREATE INDEX idx_orders_payment_id ON orders (payment_id);
CREATE INDEX idx_orders_updated_at ON orders (updated_at ASC);

CREATE INDEX idx_order_line_order_id ON order_line (order_id);

CREATE INDEX idx_outbox_unpublished ON outbox_event (published_at, occurred_at ASC);
CREATE INDEX idx_outbox_aggregate_id ON outbox_event (aggregate_id);

CREATE INDEX idx_idempotency_expires_at ON idempotency_record (expires_at);
