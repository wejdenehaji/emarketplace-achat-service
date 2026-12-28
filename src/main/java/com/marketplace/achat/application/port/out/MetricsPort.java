package com.marketplace.achat.application.port.out;

import java.time.Duration;

public interface MetricsPort {

    void recordCheckoutOutcome(String outcome, Duration duration);

    void recordStockReservation(String outcome);

    void recordPaymentAuthorization(String outcome);

    void recordCancellationOutcome(String outcome);

    void recordDlqMessage(String topic);

    void recordDuplicateEventSkipped(String eventType);
}
