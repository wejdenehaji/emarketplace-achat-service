package com.marketplace.achat.configuration;

import com.marketplace.achat.application.port.in.ManageCartUseCase;
import com.marketplace.achat.application.port.in.ReconcileWorkflowsUseCase;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
public class ScheduledJobsConfiguration {

    private final ManageCartUseCase manageCartUseCase;
    private final ReconcileWorkflowsUseCase reconcileWorkflowsUseCase;
    private final boolean jobsEnabled;

    public ScheduledJobsConfiguration(
            ManageCartUseCase manageCartUseCase,
            ReconcileWorkflowsUseCase reconcileWorkflowsUseCase,
            @Value("${achat.jobs.enabled:true}") boolean jobsEnabled
    ) {
        this.manageCartUseCase = manageCartUseCase;
        this.reconcileWorkflowsUseCase = reconcileWorkflowsUseCase;
        this.jobsEnabled = jobsEnabled;
    }

    @Scheduled(fixedDelayString = "${achat.jobs.cart-expiry-ms:300000}")
    public void expireAbandonedCarts() {
        if (jobsEnabled) {
            manageCartUseCase.expireAbandonedCarts();
        }
    }

    @Scheduled(fixedDelayString = "${achat.jobs.reconciliation-ms:30000}")
    public void reconcileStuckSagas() {
        if (jobsEnabled) {
            reconcileWorkflowsUseCase.reconcileAllStuck();
        }
    }
}
