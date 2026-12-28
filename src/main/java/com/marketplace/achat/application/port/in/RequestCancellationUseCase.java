package com.marketplace.achat.application.port.in;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.application.dto.CancellationOutcome;
import com.marketplace.achat.domain.order.OrderId;

public interface RequestCancellationUseCase {

    CancellationOutcome requestCancellation(OrderId orderId, String reason, String idempotencyKey, AuthenticatedBuyer actor);
}
