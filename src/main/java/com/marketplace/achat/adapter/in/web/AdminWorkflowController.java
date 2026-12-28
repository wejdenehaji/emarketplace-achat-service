package com.marketplace.achat.adapter.in.web;

import com.marketplace.achat.adapter.in.web.dto.OrderResponse;
import com.marketplace.achat.application.dto.WorkflowReconciliationReport;
import com.marketplace.achat.application.port.in.ReconcileWorkflowsUseCase;
import com.marketplace.achat.domain.order.OrderId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/workflows")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin Workflows", description = "Operations endpoints to inspect and reconcile stuck Saga workflows (ROLE_ADMIN)")
public class AdminWorkflowController {

    private final ReconcileWorkflowsUseCase reconcileWorkflowsUseCase;

    public AdminWorkflowController(ReconcileWorkflowsUseCase reconcileWorkflowsUseCase) {
        this.reconcileWorkflowsUseCase = reconcileWorkflowsUseCase;
    }

    @GetMapping("/stuck")
    @Operation(summary = "List orders awaiting timeout reconciliation, compensation, or delivery handoff retry")
    public ResponseEntity<List<OrderResponse>> listStuckWorkflows() {
        List<OrderResponse> stuck = reconcileWorkflowsUseCase.findStuckWorkflows().stream()
                .map(OrderResponse::from)
                .toList();
        return ResponseEntity.ok(stuck);
    }

    @PostMapping("/reconcile")
    @Operation(summary = "Reconcile all stuck Saga workflows safely using deterministic request IDs")
    public ResponseEntity<WorkflowReconciliationReport> reconcileAll() {
        return ResponseEntity.ok(reconcileWorkflowsUseCase.reconcileAllStuck());
    }

    @PostMapping("/{orderId}/reconcile")
    @Operation(summary = "Reconcile a single stuck Saga workflow")
    public ResponseEntity<WorkflowReconciliationReport.OrderReconciliationEntry> reconcileOne(@PathVariable UUID orderId) {
        return ResponseEntity.ok(reconcileWorkflowsUseCase.reconcileOrder(OrderId.of(orderId)));
    }
}
