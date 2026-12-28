package com.marketplace.achat.domain.order;

/**
 * Coordination fact tracking Livraison fulfilment handoff state.
 * Crossing into FULFILMENT_STARTED permanently blocks pre-fulfilment cancellation.
 */
public enum DeliveryHandoffState {
    NOT_READY,
    HANDOFF_PENDING,
    ACCEPTED,
    FULFILMENT_STARTED
}
