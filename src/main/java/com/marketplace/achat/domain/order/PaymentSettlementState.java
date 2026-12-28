package com.marketplace.achat.domain.order;

/**
 * Coordination fact tracking Paiement's settlement state for an order.
 * Authoritative payment truth always remains inside the Paiement bounded context.
 */
public enum PaymentSettlementState {
    NONE,
    AUTHORIZATION_PENDING,
    AUTHORIZED,
    CAPTURED,
    REJECTED,
    VOID_PENDING,
    VOIDED,
    REFUND_PENDING,
    REFUNDED
}
