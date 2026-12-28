package com.marketplace.achat.application.dto;

import com.marketplace.achat.domain.order.OrderStatus;

import java.util.List;
import java.util.UUID;

public record WorkflowReconciliationReport(
        int inspectedCount,
        int reconciledCount,
        List<OrderReconciliationEntry> entries
) {
    public record OrderReconciliationEntry(
            UUID orderId,
            OrderStatus previousStatus,
            OrderStatus currentStatus,
            String actionTaken
    ) {}
}
