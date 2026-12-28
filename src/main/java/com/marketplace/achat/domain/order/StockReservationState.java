package com.marketplace.achat.domain.order;

/**
 * Coordination fact tracking Inventory's reservation status for an order.
 * Authoritative stock truth always remains inside the Inventory bounded context.
 */
public enum StockReservationState {
    NONE,
    RESERVATION_PENDING,
    RESERVED,
    REJECTED,
    RELEASE_PENDING,
    RELEASED
}
