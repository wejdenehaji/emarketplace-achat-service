package com.marketplace.achat.adapter.out.livraison;

import com.marketplace.achat.application.port.out.LivraisonFulfilmentPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SIMULATED LOCAL STUB ADAPTER for the external Livraison bounded context.
 * Active only when achat.integrations.livraison.mode=simulated.
 */
@Component
@ConditionalOnProperty(name = "achat.integrations.livraison.mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedLivraisonFulfilmentStubAdapter implements LivraisonFulfilmentPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatedLivraisonFulfilmentStubAdapter.class);

    private final Map<String, String> fulfilmentRefsByRequestId = new ConcurrentHashMap<>();
    private final AtomicBoolean outageSimulated = new AtomicBoolean(false);

    public SimulatedLivraisonFulfilmentStubAdapter() {
        log.warn("[SIMULATED-STUB] LivraisonFulfilmentPort running in SIMULATED local stub mode (not a live Livraison microservice)");
    }

    public void reset() {
        fulfilmentRefsByRequestId.clear();
        outageSimulated.set(false);
    }

    public void setOutageSimulated(boolean outage) {
        outageSimulated.set(outage);
    }

    @Override
    public FulfilmentHandoffResult handoffOrder(FulfilmentHandoffCommand command) {
        if (outageSimulated.get()) {
            log.warn("[SIMULATED-STUB] Simulating Livraison outage for orderId={}", command.orderId().value());
            return FulfilmentHandoffResult.pendingRetry("SIMULATED_LIVRAISON_UNAVAILABLE");
        }
        String ref = fulfilmentRefsByRequestId.computeIfAbsent(
                command.requestId(),
                k -> "SHIP-SIM-" + UUID.randomUUID().toString().substring(0, 8)
        );
        return FulfilmentHandoffResult.accepted(ref);
    }
}
