package com.marketplace.achat.domain.cart;

/**
 * Lifecycle states of the Cart aggregate. Deliberately separate from OrderStatus.
 */
public enum CartStatus {
    ACTIVE,
    CHECKED_OUT,
    EXPIRED
}
