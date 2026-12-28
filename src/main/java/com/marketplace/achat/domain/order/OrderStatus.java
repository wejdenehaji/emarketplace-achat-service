package com.marketplace.achat.domain.order;

/**
 * Customer order lifecycle states owned by Achat.
 * Separate from CartStatus and separate from external payment/shipment aggregates.
 */
public enum OrderStatus {
    PENDING,
    STOCK_RESERVED,
    PAYMENT_AUTHORIZED,
    CONFIRMED,
    PROCESSING,
    SHIPPED,
    DELIVERED,
    CANCELLATION_PENDING,
    CANCELLED,
    REJECTED
}
