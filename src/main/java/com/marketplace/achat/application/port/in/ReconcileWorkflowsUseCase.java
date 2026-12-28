package com.marketplace.achat.application.port.in;

import com.marketplace.achat.application.dto.OrderView;
import com.marketplace.achat.application.dto.WorkflowReconciliationReport;
import com.marketplace.achat.domain.order.OrderId;

import java.util.List;

public interface ReconcileWorkflowsUseCase {

    List<OrderView> findStuckWorkflows();

    WorkflowReconciliationReport reconcileAllStuck();

    WorkflowReconciliationReport.OrderReconciliationEntry reconcileOrder(OrderId orderId);
}
