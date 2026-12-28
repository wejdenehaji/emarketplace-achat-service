package com.marketplace.achat.application.port.out;

import com.marketplace.achat.domain.order.AddressSnapshot;
import com.marketplace.achat.domain.order.BuyerSnapshot;
import com.marketplace.achat.domain.order.OrderId;
import com.marketplace.achat.domain.order.OrderLine;

import java.util.List;

/**
 * Output port for the Livraison bounded context (authoritative owner of fulfilment, shipments and tracking).
 */
public interface LivraisonFulfilmentPort {

    record FulfilmentHandoffCommand(
            String requestId,
            OrderId orderId,
            String correlationId,
            BuyerSnapshot buyerSnapshot,
            AddressSnapshot deliveryAddressSnapshot,
            List<OrderLine> lines
    ) {}

    enum HandoffOutcome {
        ACCEPTED,
        PENDING_RETRY
    }

    record FulfilmentHandoffResult(
            HandoffOutcome outcome,
            String fulfilmentRef,
            String reason
    ) {
        public static FulfilmentHandoffResult accepted(String fulfilmentRef) {
            return new FulfilmentHandoffResult(HandoffOutcome.ACCEPTED, fulfilmentRef, null);
        }

        public static FulfilmentHandoffResult pendingRetry(String reason) {
            return new FulfilmentHandoffResult(HandoffOutcome.PENDING_RETRY, null, reason);
        }
    }

    FulfilmentHandoffResult handoffOrder(FulfilmentHandoffCommand command);
}
